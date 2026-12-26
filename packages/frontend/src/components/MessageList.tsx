import { memo, useEffect, useMemo, useRef } from 'react';
import styles from '../pages/ChatPage.module.css';
import type { MessageDTO } from '../types';
import { hueIndex } from './avatarHue';
import { ChatIcon } from './Icons';
import { formatTime, toMillis } from './time';

interface Props {
  messages: MessageDTO[];
  userId: number;
  contactType: 'p2p' | 'group';
  emptyIcon?: boolean;
  /** 撤回自己刚发出的消息（service 校验 2 分钟窗口）。 */
  onRecall?: (messageId: string) => void;
  /** 编辑自己刚发出的消息（与撤回同窗口）。 */
  onEdit?: (message: MessageDTO) => void;
  /** 群成员 id → 显示名（@ 高亮胶囊解析与点击跳转用）。 */
  memberNames?: Map<number, string>;
  /** 点击 @ 胶囊跳资料卡。 */
  onOpenProfile?: (userId: number) => void;
}

/** 相邻消息间隔超过 5 分钟，视为新一轮，重新显示分组头与时间戳 */
const GROUP_GAP_MS = 5 * 60 * 1000;

/** 图片消息判定（与后端 ChatService.isImageContent 同口径）：data:image/ 前缀。 */
function isImageContent(content: string | undefined | null): boolean {
  return typeof content === 'string' && content.startsWith('data:image/');
}

/** 文件消息判定（与后端同口径）：JSON 且 kind=file（键序无关）。 */
function isFileContent(content: string | undefined | null): boolean {
  if (typeof content !== 'string' || !content.trim().startsWith('{')) return false;
  try {
    const parsed = JSON.parse(content) as { kind?: string };
    return parsed.kind === 'file';
  } catch {
    return false;
  }
}

interface FileMeta {
  name: string;
  size: number;
  mime?: string;
  storedName?: string;
}

function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
}

/** 文件卡：名称 + 大小 + 下载按钮（带 token 的鉴权下载走 apiFetch + blob）。 */
function FileCard({ content }: { content: string }) {
  let meta: FileMeta | null = null;
  try {
    meta = JSON.parse(content) as FileMeta;
  } catch {
    meta = null;
  }
  if (!meta || !meta.name || typeof meta.size !== 'number') {
    return <span className={styles.recalledText}>[文件]</span>;
  }
  return (
    <a
      className={styles.fileCard}
      href={meta.storedName ? `/api/chat/files/${encodeURIComponent(meta.storedName)}` : undefined}
      download={meta.name}
      title={`下载 ${meta.name}`}
    >
      <span className={styles.fileIcon}>📎</span>
      <span className={styles.fileMeta}>
        <span className={styles.fileName}>{meta.name}</span>
        <span className={styles.fileSize}>{formatSize(meta.size)}</span>
      </span>
    </a>
  );
}

/** 撤回窗口（与后端 RECALL_WINDOW 一致）：2 分钟内的自己消息显示撤回按钮。 */
const RECALL_WINDOW_MS = 2 * 60 * 1000;

function withinRecallWindow(message: MessageDTO): boolean {
  return Date.now() - toMillis(message.createdAt) < RECALL_WINDOW_MS;
}

/**
 * 把扁平消息切成「组」。
 *
 * 旧实现给每条消息都渲染一个时间戳，同一人连发三条就出现三行时间，
 * 视觉上就是一片散落的小字。这里改为：
 * - 同一人、间隔 < 5 分钟 → 并入同组，时间戳只在组尾出现一次；
 * - 换人、或间隔超时 → 开新组，带发送者名（仅群聊且非自己）。
 */
interface Group {
  key: string;
  senderId: number;
  senderName: string;
  isMe: boolean;
  items: MessageDTO[];
  showHeader: boolean;
}

function buildGroups(messages: MessageDTO[], userId: number, contactType: 'p2p' | 'group'): Group[] {
  const groups: Group[] = [];
  let prev: MessageDTO | null = null;

  for (let i = 0; i < messages.length; i++) {
    const m = messages[i];
    if (!m) continue;
    const isMe = m.senderId === userId;
    const sameSender = prev !== null && prev.senderId === m.senderId;
    const withinGap = prev !== null && Math.abs(toMillis(m.createdAt) - toMillis(prev.createdAt)) < GROUP_GAP_MS;
    const continues = sameSender && withinGap;
    const last = groups[groups.length - 1];

    if (continues && last) {
      last.items.push(m);
    } else {
      groups.push({
        key: `${m.createdAt}-${m.senderId}-${i}`,
        senderId: m.senderId,
        senderName: m.senderName,
        isMe,
        items: [m],
        // 仅群聊展示发言人名字，私聊头像已足够表达身份
        showHeader: contactType === 'group' && !isMe,
      });
    }
    prev = m;
  }
  return groups;
}

function MessageListInner({ messages, userId, contactType, emptyIcon, onRecall, onEdit, memberNames, onOpenProfile }: Props) {
  const bottomRef = useRef<HTMLDivElement>(null);
  const groups = useMemo(() => buildGroups(messages, userId, contactType), [messages, userId, contactType]);

  /* 消息列表变化时自动滚到底部：切换会话、收到新消息都会触发。
     此前依赖数组为空，只在挂载时滚一次，导致进入应用后新消息永远停在上方、
     切到别的会话再切回来也停在旧位置。 */
  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages]);

  if (messages.length === 0) {
    return (
      <div className={styles.empty}>
        {emptyIcon && <ChatIcon size={40} className={styles.emptyIcon} />}
        <span className={styles.emptyTitle}>还没有消息</span>
        <span className={styles.emptyHint}>在下方输入框发送第一条消息，开始这段对话。</span>
      </div>
    );
  }

  return (
    <>
      {groups.map((g) => (
        <div key={g.key} className={`${styles.msgGroup} ${g.isMe ? styles.msgGroupMine : ''}`}>
          {g.showHeader && (
            <div className={styles.msgHeader}>
              <span
                className={`${styles.msgAvatar} ${styles[`hue${hueIndex(g.senderId)}` as keyof typeof styles] ?? ''}`}
              >
                {g.senderName.charAt(0).toUpperCase()}
              </span>
              <span className={styles.msgSender}>{g.senderName}</span>
            </div>
          )}
          <div className={styles.msgStack}>
            {g.items.map((m, idx) => (
              <div
                key={`${m.createdAt}-${idx}`}
                data-message-id={m.id ?? undefined}
                className={`${styles.bubble} ${g.isMe ? styles.bubbleMine : styles.bubbleOther}`}
              >
                {m.recalled ? (
                  <span className={styles.recalledText}>消息已撤回</span>
                ) : isFileContent(m.content) ? (
                  <FileCard content={m.content} />
                ) : isImageContent(m.content) ? (
                  <img
                    className={styles.msgImage}
                    src={m.content}
                    alt="图片消息"
                    loading="lazy"
                    onError={(e) => {
                      // 脏数据（外链/损坏 base64）退化为占位文本，不渲染破图图标
                      (e.target as HTMLImageElement).style.display = 'none';
                    }}
                  />
                ) : (
                  <>
                    {renderWithMentions(m.content, m.mentions, memberNames, onOpenProfile)}
                    {m.edited && <sup className={styles.editedMark}>已编辑</sup>}
                  </>
                )}
                {/* 自己的消息且在窗口内：撤回 + 编辑双入口 */}
                {m.recalled !== true && g.isMe && m.id && withinRecallWindow(m) && (
                  <span className={styles.msgActions}>
                    {onEdit && (
                      <button
                        type="button"
                        className={styles.recallBtn}
                        onClick={() => m.id && onEdit(m)}
                        aria-label="编辑消息"
                        title="编辑（2 分钟内）"
                      >
                        编辑
                      </button>
                    )}
                    {onRecall && (
                      <button
                        type="button"
                        className={styles.recallBtn}
                        onClick={() => m.id && onRecall(m.id)}
                        aria-label="撤回消息"
                        title="撤回（2 分钟内）"
                      >
                        撤回
                      </button>
                    )}
                  </span>
                )}
              </div>
            ))}
          </div>
          <span className={styles.msgTime}>{formatTime(g.items[g.items.length - 1]?.createdAt)}</span>
        </div>
      ))}
      <div ref={bottomRef} />
    </>
  );
}

export const MessageList = memo(MessageListInner);

/**
 * 渲染带 @ 提及高亮的文本：@昵称 变为胶囊（点击跳资料卡）。
 * 解析依据 mentions（被 @ 的用户 id）+ memberNames（id→显示名）——
 * 文本里出现与成员名匹配的 @token 才高亮（防用户手打假 @）。
 */
function renderWithMentions(
  content: string,
  mentions: number[] | undefined | null,
  memberNames: Map<number, string> | undefined,
  onOpenProfile?: (userId: number) => void,
): React.ReactNode {
  if (!mentions || mentions.length === 0 || !memberNames || memberNames.size === 0) {
    return content;
  }
  const tokens = mentions
    .map((id) => ({ id, name: memberNames.get(id) }))
    .filter((t): t is { id: number; name: string } => Boolean(t.name));
  if (tokens.length === 0) return content;
  const parts: React.ReactNode[] = [];
  let rest = content;
  let key = 0;
  // 逐个找到 @name 的首次出现，切段
  for (const { id, name } of tokens) {
    const marker = `@${name}`;
    const idx = rest.indexOf(marker);
    if (idx >= 0) {
      if (idx > 0) parts.push(rest.slice(0, idx));
      parts.push(
        <button
          type="button"
          key={`m-${key++}`}
          className="mention-chip"
          onClick={() => onOpenProfile?.(id)}
        >
          {marker}
        </button>,
      );
      rest = rest.slice(idx + marker.length);
    }
  }
  if (rest) parts.push(rest);
  return parts.length > 0 ? parts : content;
}
