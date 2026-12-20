/**
 * 透明解密 hook：把消息列表中的 E2EE 密文解密为明文（异步）。
 *
 * 不改动消息的加载/推送路径——convMessages 里始终存服务端原始数据（密文），
 * 这里用「id → 明文」的覆盖层渲染。好处：
 * - 不引入异步 setState 竞态（加载/WS 回调保持同步）；
 * - 切换会话、重连、多端同步都不会打乱原始数据流；
 * - 密文只在渲染这一刻解密，服务端/缓存里始终是密文。
 */
import { useEffect, useRef, useState } from 'react';
import { useE2ee } from '../context/E2eeContext';
import { isEnvelope } from '../crypto/session';
import type { MessageDTO } from '../types';

const IDENTIFIER = (m: MessageDTO) => m.id || `${m.createdAt}-${m.senderId}`;

export function useE2eeDecrypt(messages: MessageDTO[], convKey: string | null): MessageDTO[] {
  const { manager } = useE2ee();
  const [plain, setPlain] = useState<Map<string, string>>(new Map());
  const convRef = useRef<string | null>(null);

  // 切换会话清空明文覆盖层，避免跨会话串消息
  useEffect(() => {
    if (convRef.current !== convKey) {
      convRef.current = convKey;
      setPlain(new Map());
    }
  }, [convKey]);

  useEffect(() => {
    if (!convKey) return;
    let cancelled = false;
    const encrypted = messages.filter((m) => isEnvelope(m.content));
    if (encrypted.length === 0) return;

    (async () => {
      const updates = new Map<string, string>();
      for (const m of encrypted) {
        const key = IDENTIFIER(m);
        if (plain.has(key)) continue;
        try {
          const decoded = await manager.decryptMessage(convKey, m.content);
          updates.set(key, decoded);
        } catch {
          // 无握手信息/密钥不匹配：保留密文原文（显示占位），不崩溃
        }
      }
      if (cancelled || updates.size === 0) return;
      setPlain((prev) => {
        const next = new Map(prev);
        for (const [k, v] of updates) next.set(k, v);
        return next;
      });
    })();
    return () => {
      cancelled = true;
    };
    // plain 不作为依赖（否则解密后重跑）；只在 messages/convKey 变化时重新扫描
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [messages, convKey, manager]);

  // 应用覆盖层：命中明文则替换 content
  if (plain.size === 0) return messages;
  return messages.map((m) => {
    const decoded = plain.get(IDENTIFIER(m));
    return decoded !== undefined ? { ...m, content: decoded } : m;
  });
}
