import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AuthInfo } from '../types';

/**
 * WebSocketContext 承担长连接生命周期：首帧认证、心跳、指数退避重连。
 * 用假 WebSocket 类替换全局 WebSocket，把「网络」变成可观察、可操纵的对象：
 * - instances 数组记录每一次 new WebSocket（连接次数/时机的观测）；
 * - sent 数组记录每一帧出站数据（auth / ping / 业务帧的观测）；
 * - 手动回调 onopen / onclose / onmessage 模拟服务端行为；
 * - 假计时器驱动心跳与退避的时间断言。
 * auth 依赖用 vi.mock 替换成可变状态，直接喂 token，隔离真实 AuthProvider 的轮询副作用。
 */

const authState = vi.hoisted(() => ({ auth: null as AuthInfo | null }));

vi.mock('./AuthContext', () => ({
  useAuth: () => ({ auth: authState.auth }),
}));

import { useWs, WebSocketProvider } from './WebSocketContext';

const mkAuth = (token: string): AuthInfo => ({ token, userId: 1, username: 'alice', nickname: 'Alice' });

/** 假 WebSocket：记录构造、出站帧，行为由测试手动驱动 */
class FakeWebSocket {
  static CONNECTING = 0;
  static OPEN = 1;
  static CLOSING = 2;
  static CLOSED = 3;
  static instances: FakeWebSocket[] = [];

  url: string;
  readyState = FakeWebSocket.CONNECTING;
  sent: string[] = [];
  onopen: ((ev?: unknown) => void) | null = null;
  onmessage: ((ev: { data: string }) => void) | null = null;
  onclose: ((ev?: unknown) => void) | null = null;
  onerror: ((ev?: unknown) => void) | null = null;

  constructor(url: string) {
    this.url = url;
    FakeWebSocket.instances.push(this);
  }

  send(data: string): void {
    this.sent.push(data);
  }

  close(): void {
    this.readyState = FakeWebSocket.CLOSED;
    this.onclose?.();
  }
}

const lastWs = (): FakeWebSocket => FakeWebSocket.instances[FakeWebSocket.instances.length - 1] as FakeWebSocket;

/** 模拟「连接建立成功」：状态先转 OPEN 再触发 onopen（真实浏览器如此） */
const openWs = (ws: FakeWebSocket) =>
  act(() => {
    ws.readyState = FakeWebSocket.OPEN;
    ws.onopen?.();
  });

/** 模拟「服务端断开」：状态转 CLOSED 并触发 onclose */
const serverCloseWs = (ws: FakeWebSocket) =>
  act(() => {
    ws.readyState = FakeWebSocket.CLOSED;
    ws.onclose?.();
  });

const renderWs = () => renderHook(() => useWs(), { wrapper: WebSocketProvider });

beforeEach(() => {
  vi.useFakeTimers();
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('连接建立与首帧认证', () => {
  it('没有 token 时完全不建立连接（未登录不该占网络资源）', () => {
    authState.auth = null;
    const { result } = renderWs();
    expect(FakeWebSocket.instances).toHaveLength(0);
    expect(result.current.send({ type: 'chat' })).toBe(false);
  });

  it('有 token 时挂载即建立连接，URL 指向聊天 ws 端点', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    expect(FakeWebSocket.instances).toHaveLength(1);
    expect(lastWs().url).toContain('/ws/chat');
    expect(lastWs().url).toMatch(/^ws:/);
  });

  it('连接建立后第一帧发送 auth，token 走首帧而不是 URL（防泄漏进网关日志）', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    const ws = lastWs();
    expect(ws.url.includes('tok-1')).toBe(false);
    openWs(ws);
    expect(ws.sent[0]).toBe(JSON.stringify({ type: 'auth', token: 'tok-1' }));
  });

  it('连接建立后 connected 变为 true', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    expect(result.current.connected).toBe(false);
    openWs(lastWs());
    expect(result.current.connected).toBe(true);
  });
});

describe('send 的防御语义', () => {
  it('连接尚在 CONNECTING 时 send 返回 false，帧不落网', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const ws = lastWs();
    expect(ws.readyState).toBe(FakeWebSocket.CONNECTING);
    expect(result.current.send({ type: 'chat', content: 'hi' })).toBe(false);
    expect(ws.sent).toHaveLength(0);
  });

  it('OPEN 状态下 send 返回 true，帧以 JSON 序列化发出', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const ws = lastWs();
    openWs(ws);
    expect(result.current.send({ type: 'chat', content: 'hi' })).toBe(true);
    expect(ws.sent).toContain(JSON.stringify({ type: 'chat', content: 'hi' }));
  });

  it('断线后 send 返回 false（调用方据此保留输入，不静默丢消息）', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const ws = lastWs();
    openWs(ws);
    serverCloseWs(ws);
    expect(result.current.connected).toBe(false);
    expect(result.current.send({ type: 'chat', content: 'hi' })).toBe(false);
  });
});

describe('断线重连：指数退避', () => {
  it('断开后退避起始 1s：999ms 内不重连，满 1s 才重连', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    const first = lastWs();
    openWs(first);
    serverCloseWs(first);
    expect(FakeWebSocket.instances).toHaveLength(1);

    vi.advanceTimersByTime(999);
    expect(FakeWebSocket.instances).toHaveLength(1);

    vi.advanceTimersByTime(1);
    expect(FakeWebSocket.instances).toHaveLength(2);
  });

  it('第二次断开的退避时长翻倍为 2s', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    const first = lastWs();
    openWs(first);
    serverCloseWs(first);
    vi.advanceTimersByTime(1000); // 第一次重连完成（仍 CONNECTING）

    const second = lastWs();
    serverCloseWs(second);
    vi.advanceTimersByTime(1999);
    expect(FakeWebSocket.instances).toHaveLength(2);

    vi.advanceTimersByTime(1);
    expect(FakeWebSocket.instances).toHaveLength(3);
  });

  it('退避时长封顶 30s，不会无限增长', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    let current = lastWs();
    openWs(current);

    // 连续断开 5 次：退避依次 1s, 2s, 4s, 8s, 16s，此后被封顶到 30s
    for (let i = 0; i < 5; i++) {
      serverCloseWs(current);
      vi.advanceTimersByTime(1000 * 2 ** i);
      current = lastWs();
    }
    serverCloseWs(current);

    const before = FakeWebSocket.instances.length;
    vi.advanceTimersByTime(29_999);
    expect(FakeWebSocket.instances).toHaveLength(before);

    vi.advanceTimersByTime(1);
    expect(FakeWebSocket.instances).toHaveLength(before + 1);
  });

  it('成功重连一次后退避重置回 1s（网络恢复后快速回归正常节奏）', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    const first = lastWs();
    openWs(first);
    serverCloseWs(first);
    vi.advanceTimersByTime(1000);

    // 新连接成功建立 → 退避应已重置
    const second = lastWs();
    openWs(second);
    serverCloseWs(second);

    vi.advanceTimersByTime(999);
    expect(FakeWebSocket.instances).toHaveLength(2);
    vi.advanceTimersByTime(1);
    expect(FakeWebSocket.instances).toHaveLength(3);
  });

  it('onerror 走 close 流程：同样安排重连，而不是遗留僵尸连接', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    const ws = lastWs();
    openWs(ws);
    act(() => {
      ws.onerror?.();
    });
    expect(FakeWebSocket.instances).toHaveLength(1);
    vi.advanceTimersByTime(1000);
    expect(FakeWebSocket.instances).toHaveLength(2);
  });

  it('组件卸载后不再重连（页面离开不再偷跑网络）', () => {
    authState.auth = mkAuth('tok-1');
    const { unmount } = renderWs();
    const ws = lastWs();
    openWs(ws);
    serverCloseWs(ws);
    unmount();

    vi.advanceTimersByTime(120_000);
    expect(FakeWebSocket.instances).toHaveLength(1);
  });
});

describe('connectionEpoch：断线补偿的依据', () => {
  it('初始为 0，首次连上变为 1', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    expect(result.current.connectionEpoch).toBe(0);
    openWs(lastWs());
    expect(result.current.connectionEpoch).toBe(1);
  });

  it('断开后重新连上时自增，消费方据此重拉错过的数据', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const first = lastWs();
    openWs(first);
    expect(result.current.connectionEpoch).toBe(1);

    serverCloseWs(first);
    vi.advanceTimersByTime(1000);
    openWs(lastWs());
    expect(result.current.connectionEpoch).toBe(2);
  });
});

describe('subscribe 帧分发', () => {
  it('订阅的 action 帧到达时 handler 收到完整解析后的数据', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const ws = lastWs();
    openWs(ws);

    const frames: Array<Record<string, unknown>> = [];
    result.current.subscribe('message', (d) => frames.push(d));

    ws.onmessage?.({ data: JSON.stringify({ action: 'message', from: 'bob', content: 'hi' }) });
    expect(frames).toHaveLength(1);
    expect(frames[0]).toMatchObject({ action: 'message', from: 'bob', content: 'hi' });
  });

  it('同一 action 多个 handler 全部收到（会话页 + 通知逻辑并存）', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const ws = lastWs();
    openWs(ws);

    let gotA = 0;
    let gotB = 0;
    result.current.subscribe('presence', () => {
      gotA++;
    });
    result.current.subscribe('presence', () => {
      gotB++;
    });
    ws.onmessage?.({ data: JSON.stringify({ action: 'presence', online: true }) });

    expect(gotA).toBe(1);
    expect(gotB).toBe(1);
  });

  it('退订后不再收到该 action 的帧', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const ws = lastWs();
    openWs(ws);

    let got = 0;
    const off = result.current.subscribe('message', () => {
      got++;
    });
    ws.onmessage?.({ data: JSON.stringify({ action: 'message', seq: 1 }) });
    expect(got).toBe(1);

    off();
    ws.onmessage?.({ data: JSON.stringify({ action: 'message', seq: 2 }) });
    expect(got).toBe(1);
  });

  it('未订阅的 action 不会触发 handler；非法 JSON 帧不抛错', () => {
    authState.auth = mkAuth('tok-1');
    const { result } = renderWs();
    const ws = lastWs();
    openWs(ws);

    let got = 0;
    result.current.subscribe('message', () => {
      got++;
    });

    expect(() => {
      ws.onmessage?.({ data: 'not-json{{' });
    }).not.toThrow();
    ws.onmessage?.({ data: JSON.stringify({ action: 'presence', online: true }) });
    expect(got).toBe(0);
  });
});

describe('心跳', () => {
  it('连接期间每 45s 发一帧 ping，持续续期在线 TTL', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    const ws = lastWs();
    openWs(ws);
    const pingFrame = JSON.stringify({ type: 'ping' });
    const pingCount = () => ws.sent.filter((s) => s === pingFrame).length;

    vi.advanceTimersByTime(44_999);
    expect(pingCount()).toBe(0);

    vi.advanceTimersByTime(1);
    expect(pingCount()).toBe(1);

    vi.advanceTimersByTime(45_000);
    expect(pingCount()).toBe(2);
  });

  it('断开后心跳停止，不再发无意义的 ping', () => {
    authState.auth = mkAuth('tok-1');
    renderWs();
    const ws = lastWs();
    openWs(ws);
    serverCloseWs(ws);

    vi.advanceTimersByTime(135_000);
    const pingFrame = JSON.stringify({ type: 'ping' });
    expect(ws.sent.filter((s) => s === pingFrame).length).toBe(0);
  });
});
