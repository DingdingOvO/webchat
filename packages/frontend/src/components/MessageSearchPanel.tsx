/**
 * 会话内消息搜索面板。
 *
 * 设计要点：
 * - 只搜索当前打开的会话（convKey 由 ChatPage 传入），后端会做归属校验。
 * - 300ms 防抖 + 递增序号丢弃过期响应（与「添加好友」搜索同样的模式）。
 * - 高亮走 messageSearch.ts 的纯函数（正则已转义，输入含元字符也安全）。
 * - 点击结果回调 onJump(messageId)，由 ChatPage 滚动定位到那条消息。
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { apiFetch } from '../config/apiClient';
import { useAuth } from '../context/AuthContext';
import type { MessageDTO } from '../types';
import { DismissIcon, SearchIcon } from './Icons';
import styles from './MessageSearchPanel.module.css';
import { highlightSegments, previewContent } from './messageSearch';
import { formatTime } from './time';

interface Props {
  convKey: string;
  convName: string;
  onClose: () => void;
  onJump: (messageId: string) => void;
}

export default function MessageSearchPanel({ convKey, convName, onClose, onJump }: Props) {
  const { auth } = useAuth();
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<MessageDTO[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [searched, setSearched] = useState(false);
  const debounce = useRef<ReturnType<typeof setTimeout> | null>(null);
  const seq = useRef(0);

  const runSearch = useCallback(
    (q: string) => {
      const trimmed = q.trim();
      if (!trimmed || !auth) {
        setResults([]);
        setSearched(false);
        setLoading(false);
        return;
      }
      const mySeq = ++seq.current;
      setLoading(true);
      setSearched(true);
      setError('');
      apiFetch(`/api/chat/search?q=${encodeURIComponent(trimmed)}&convKey=${encodeURIComponent(convKey)}`, {
        headers: { Authorization: `Bearer ${auth.token}`, 'X-Auth-Token': auth.token },
      })
        .then(async (res) => {
          if (!res.ok) {
            if (res.status === 403) throw new Error('无权搜索该会话');
            throw new Error('搜索失败，请重试');
          }
          return (await res.json()) as MessageDTO[];
        })
        .then((data) => {
          if (mySeq !== seq.current) return; // 过期响应丢弃
          setResults(data);
        })
        .catch((e: unknown) => {
          if (mySeq !== seq.current) return;
          setResults([]);
          setError(e instanceof Error ? e.message : '搜索失败');
        })
        .finally(() => {
          if (mySeq === seq.current) setLoading(false);
        });
    },
    [auth, convKey],
  );

  const handleChange = (value: string) => {
    setQuery(value);
    if (debounce.current) clearTimeout(debounce.current);
    debounce.current = setTimeout(() => runSearch(value), 300);
  };

  useEffect(
    () => () => {
      if (debounce.current) clearTimeout(debounce.current);
    },
    [],
  );

  return (
    <div className={styles.panel} role="dialog" aria-label="搜索消息">
      <div className={styles.head}>
        <span className={styles.title}>在「{convName}」中搜索</span>
        <button className={styles.close} onClick={onClose} aria-label="关闭搜索">
          <DismissIcon size={16} />
        </button>
      </div>
      <div className={styles.inputWrap}>
        <SearchIcon size={16} />
        <input
          className={styles.input}
          value={query}
          onChange={(e) => handleChange(e.target.value)}
          placeholder="输入关键词…"
          autoFocus
          aria-label="搜索关键词"
        />
        {loading && <span className={styles.spinner} aria-label="搜索中" />}
      </div>

      <div className={styles.results}>
        {error && <div className={styles.hint}>{error}</div>}
        {!error && searched && !loading && results.length === 0 && (
          <div className={styles.hint}>没有找到匹配的消息</div>
        )}
        {!searched && <div className={styles.hint}>输入关键词搜索本会话的历史消息</div>}
        {results.map((m) => (
          <button
            key={m.id ?? `${m.createdAt}-${m.senderId}`}
            className={styles.result}
            onClick={() => m.id && onJump(m.id)}
          >
            <div className={styles.resultMeta}>
              <span className={styles.sender}>{m.senderName}</span>
              <span className={styles.time}>{formatTime(m.createdAt)}</span>
            </div>
            <div className={styles.snippet}>
              {highlightSegments(previewContent(m.content, m.recalled), query).map((seg, i) =>
                seg.hit ? (
                  <mark key={i} className={styles.mark}>
                    {seg.text}
                  </mark>
                ) : (
                  <span key={i}>{seg.text}</span>
                ),
              )}
            </div>
          </button>
        ))}
      </div>
    </div>
  );
}
