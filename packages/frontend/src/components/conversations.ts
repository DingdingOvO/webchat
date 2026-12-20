import type { Contact, GroupDTO, MessageDTO, UserDTO } from '../types';
import { toMillis } from './time';

/**
 * 由好友与群组派生完整联系人列表——消息 tab 的会话入口与点开聊天都依赖它。
 * 会话键按双方 id 大小规范化，保证与后端 conversationKey 一致（A→B、B→A 同一会话）。
 * 抽出为纯函数是为了让「接受好友 / 建群后重建联系人」与首屏用同一份规则，
 * 避免各处重复实现导致新好友要刷新才出现。
 */
export function buildContacts(friends: UserDTO[], groups: GroupDTO[], userId: number): Contact[] {
  return [
    ...friends.map((u) => ({
      key: `p2p:${Math.min(userId, u.id)}:${Math.max(userId, u.id)}`,
      type: 'p2p' as const,
      name: u.nickname || u.username,
      user: u,
    })),
    ...groups.map((g) => ({
      key: `group:${g.id}`,
      type: 'group' as const,
      name: g.name,
      group: g,
    })),
  ];
}

export interface Conversation {
  key: string;
  name: string;
  type: 'p2p' | 'group';
  lastMessage: string;
  /**
   * 正常应为 ISO-8601 字符串（后端已关闭 WRITE_DATES_AS_TIMESTAMPS）。
   * 但历史数据、Redis 热缓存里可能残留浮点秒数，因此放宽为
   * string | number，读取时一律经 toMillis() 归一化，不直接比较。
   */
  lastTime: string | number;
  unread: number;
}

/** 会话列表预览：图片 → [图片]；文件 → [文件] 名称；其余原文。 */
function previewOf(content: string): string {
  if (content.startsWith('data:image/')) return '[图片]';
  if (content.trim().startsWith('{')) {
    try {
      const parsed = JSON.parse(content) as { kind?: string; name?: string };
      if (parsed.kind === 'file') return `[文件] ${parsed.name ?? ''}`.trim();
    } catch {
      /* 非对象 JSON 走原文 */
    }
  }
  return content;
}

export function buildConversations(
  convMessages: Map<string, MessageDTO[]>,
  contacts: Contact[],
  unreadMap: Map<string, number>,
): Conversation[] {
  const result: Conversation[] = [];
  for (const [key, msgs] of convMessages) {
    if (msgs.length === 0) continue;
    const last = msgs[msgs.length - 1];
    if (!last) continue;
    const contact = contacts.find((c) => c.key === key);
    result.push({
      key,
      name: contact?.name || key,
      type: contact?.type || 'p2p',
      /* 图片/文件消息在会话列表预览为占位——base64 与元数据 JSON 塞预览既无用又卡渲染 */
      lastMessage: previewOf(last.content),
      lastTime: last.createdAt,
      unread: unreadMap.get(key) || 0,
    });
  }
  /* 必须用 toMillis 归一化再比。
     直接 new Date(秒数) 会得到 1970 年，new Date("秒数字符串") 会得到
     Invalid Date → getTime() 为 NaN → 排序静默失效，列表顺序随机。 */
  result.sort((a, b) => toMillis(b.lastTime) - toMillis(a.lastTime));
  return result;
}
