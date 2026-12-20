import { createContext, type ReactNode, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { wsUrl } from '../config/apiClient';
import { useAuth } from './AuthContext';

type WsMessage = Record<string, unknown>;

interface WsContextValue {
  connected: boolean;
  /** 连接序号：每次「断开后重新连上」自增。消费方据此触发断线窗口的数据补偿（如重拉当前会话）。 */
  connectionEpoch: number;
  /** 发送一帧。返回是否真的发出（连接 OPEN 才可能）——调用方据此保留输入内容并提示，而不是无声丢失。 */
  send: (msg: WsMessage) => boolean;
  subscribe: (action: string, handler: (data: WsMessage) => void) => () => void;
}

const WsContext = createContext<WsContextValue | null>(null);

export function WebSocketProvider({ children }: { children: ReactNode }) {
  const { auth } = useAuth();
  const wsRef = useRef<WebSocket | null>(null);
  const handlersRef = useRef<Map<string, Set<(data: WsMessage) => void>>>(new Map());
  const [connected, setConnected] = useState(false);
  const [connectionEpoch, setConnectionEpoch] = useState(0);
  /* 心跳定时器：每 45s 发一帧 ping——刷新服务端在线键 TTL（实例崩溃后状态最迟 2 分钟自动过期），
     也让代理/负载均衡不因空闲掐掉长连接。 */
  const heartbeatTimer = useRef<ReturnType<typeof setInterval> | null>(null);
  const reconnectTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const reconnectDelay = useRef(1000); // 指数退避起始 1s
  /* 用 ref 保存最新 token：重连定时器里的闭包要拿「当前」token，
     否则重新登录后仍会用旧 token 去连。 */
  const tokenRef = useRef<string | undefined>(auth?.token);
  tokenRef.current = auth?.token;
  /* 组件是否仍挂载：避免卸载后定时器再触发连接 */
  const aliveRef = useRef(true);
  /* connect 的自引用，供重连定时器调用而不进入依赖数组 */
  const connectRef = useRef<() => void>(() => {});

  const connect = useCallback(() => {
    const token = tokenRef.current;
    if (!token) return;
    if (wsRef.current?.readyState === WebSocket.OPEN) return;
    if (wsRef.current?.readyState === WebSocket.CONNECTING) return;

    // token 改走首帧 auth，不进 URL query：避免泄漏到代理/网关日志，
    // 也规避 sandbox 路由参数与 token 拼接后被后端截错的问题。
    const sandboxParams = location.search || '';
    const url = wsUrl(`/ws/chat${sandboxParams}`);
    const ws = new WebSocket(url);

    ws.onopen = () => {
      // 首帧认证：连接建立后立即发送 token，服务端认证通过前不处理任何业务帧。
      ws.send(JSON.stringify({ type: 'auth', token }));
      setConnected(true);
      // 断开后重连成功 → epoch +1，消费方借此重拉断线窗口内错过的数据。
      setConnectionEpoch((epoch) => epoch + 1);
      reconnectDelay.current = 1000;
      if (reconnectTimer.current) {
        clearTimeout(reconnectTimer.current);
        reconnectTimer.current = null;
      }
      // 心跳：连接健康期间持续续期在线 TTL；只在 OPEN 时发送
      heartbeatTimer.current = setInterval(() => {
        if (wsRef.current === ws && ws.readyState === WebSocket.OPEN) {
          ws.send(JSON.stringify({ type: 'ping' }));
        }
      }, 45_000);
    };

    ws.onmessage = (e) => {
      try {
        const msg = JSON.parse(e.data) as WsMessage;
        const action = msg.action as string;
        const handlers = handlersRef.current.get(action);
        if (handlers) handlers.forEach((fn) => fn(msg));
      } catch {
        /* ignore parse errors */
      }
    };

    ws.onclose = () => {
      setConnected(false);
      wsRef.current = null;
      if (heartbeatTimer.current) {
        clearInterval(heartbeatTimer.current);
        heartbeatTimer.current = null;
      }
      if (!aliveRef.current || !tokenRef.current) return;
      const delay = reconnectDelay.current;
      reconnectDelay.current = Math.min(reconnectDelay.current * 2, 30000); // 指数退避，最大 30s
      reconnectTimer.current = setTimeout(() => connectRef.current(), delay);
    };

    ws.onerror = () => ws.close();
    wsRef.current = ws;
  }, []);

  // 让重连定时器能调到最新的 connect，同时保持 connect 引用稳定
  connectRef.current = connect;

  const disconnect = useCallback(() => {
    if (reconnectTimer.current) {
      clearTimeout(reconnectTimer.current);
      reconnectTimer.current = null;
    }
    if (heartbeatTimer.current) {
      clearInterval(heartbeatTimer.current);
      heartbeatTimer.current = null;
    }
    // 先摘掉 onclose，避免主动断开又触发一次重连
    const ws = wsRef.current;
    wsRef.current = null;
    if (ws) {
      ws.onclose = null;
      ws.close();
    }
    setConnected(false);
  }, []);

  /* 只在「有无 token」或「token 本身变化」时重建连接。
     原先依赖整个 auth 对象，任何身份信息变动都会把长连接掐断重连。 */
  const token = auth?.token;
  useEffect(() => {
    aliveRef.current = true;
    if (token) connect();
    else disconnect();
    return () => {
      aliveRef.current = false;
      disconnect();
    };
  }, [token, connect, disconnect]);

  /** 返回是否真的发出：断线时返回 false，调用方保留输入内容并提示，而不是无声吞掉。 */
  const send = useCallback((msg: WsMessage) => {
    if (wsRef.current?.readyState === WebSocket.OPEN) {
      wsRef.current.send(JSON.stringify(msg));
      return true;
    }
    return false;
  }, []);

  const subscribe = useCallback((action: string, handler: (data: WsMessage) => void) => {
    if (!handlersRef.current.has(action)) {
      handlersRef.current.set(action, new Set());
    }
    handlersRef.current.get(action)?.add(handler);
    return () => {
      handlersRef.current.get(action)?.delete(handler);
    };
  }, []);

  const value = useMemo(
    () => ({ connected, connectionEpoch, send, subscribe }),
    [connected, connectionEpoch, send, subscribe]
  );

  return <WsContext.Provider value={value}>{children}</WsContext.Provider>;
}

export function useWs() {
  const ctx = useContext(WsContext);
  if (!ctx) throw new Error('useWs must be used within WebSocketProvider');
  return ctx;
}
