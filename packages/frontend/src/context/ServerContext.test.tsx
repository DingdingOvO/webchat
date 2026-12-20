import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import React from 'react';
import { ServerProvider, useServer } from './ServerContext';

/**
 * ServerContext 决定启动时是否先出「选择服务器」页：
 * resetServer / selectServer 是用户自救与首次配置的唯一入口。
 * 钉住状态翻转与 localStorage 的持久化（jsdom 自带 localStorage）。
 */

const wrapper = ({ children }: { children: React.ReactNode }) => <ServerProvider>{children}</ServerProvider>;

beforeEach(() => {
  localStorage.clear();
  window.__WEBCHAT_CONFIG__ = undefined;
});

afterEach(() => {
  cleanup();
});

describe('ServerContext 初始状态', () => {
  it('本地与配置都没有服务器地址时，需要进入选择页', () => {
    const { result } = renderHook(() => useServer(), { wrapper });
    expect(result.current.needsSelection).toBe(true);
    expect(result.current.serverUrl).toBe('');
  });

  it('localStorage 里已有服务器地址时不再进入选择页', () => {
    localStorage.setItem('webchat_server_url', 'https://example.com');
    const { result } = renderHook(() => useServer(), { wrapper });
    expect(result.current.needsSelection).toBe(false);
    expect(result.current.serverUrl).toBe('https://example.com');
  });
});

describe('ServerContext selectServer', () => {
  it('提交地址后退出选择页，地址归一化并保存到 localStorage', () => {
    const { result } = renderHook(() => useServer(), { wrapper });
    act(() => result.current.selectServer('http://192.168.1.5:8080'));
    expect(result.current.needsSelection).toBe(false);
    expect(result.current.serverUrl).toBe('http://192.168.1.5:8080');
    expect(localStorage.getItem('webchat_server_url')).toBe('http://192.168.1.5:8080');
  });

  it('裸域名自动补 https 协议（用户不必输全 URL）', () => {
    const { result } = renderHook(() => useServer(), { wrapper });
    act(() => result.current.selectServer('example.com'));
    expect(result.current.serverUrl).toBe('https://example.com');
    expect(localStorage.getItem('webchat_server_url')).toBe('https://example.com');
  });

  it('结尾斜杠会被去掉，避免拼接出双斜杠地址', () => {
    const { result } = renderHook(() => useServer(), { wrapper });
    act(() => result.current.selectServer('https://example.com/'));
    expect(result.current.serverUrl).toBe('https://example.com');
  });
});

describe('ServerContext resetServer', () => {
  it('resetServer 后回到选择页，并清掉 localStorage 里的地址', () => {
    localStorage.setItem('webchat_server_url', 'https://example.com');
    const { result } = renderHook(() => useServer(), { wrapper });
    expect(result.current.needsSelection).toBe(false);

    act(() => result.current.resetServer());

    expect(result.current.needsSelection).toBe(true);
    expect(result.current.serverUrl).toBe('');
    expect(localStorage.getItem('webchat_server_url')).toBeNull();
  });

  it('reset 后重新 selectServer 可以再次进入会话（自救路径闭环）', () => {
    const { result } = renderHook(() => useServer(), { wrapper });
    act(() => result.current.selectServer('https://first.example.com'));
    act(() => result.current.resetServer());
    expect(result.current.needsSelection).toBe(true);

    act(() => result.current.selectServer('https://second.example.com'));
    expect(result.current.needsSelection).toBe(false);
    expect(result.current.serverUrl).toBe('https://second.example.com');
  });
});
