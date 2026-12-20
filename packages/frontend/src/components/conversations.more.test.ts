import { describe, expect, it } from 'vitest';
import type { Contact, GroupDTO, MessageDTO, UserDTO } from '../types';
import { buildContacts, buildConversations } from './conversations';

/**
 * buildContacts / buildConversations 是「消息 tab」列表的全部数据来源：
 * 在线状态、群成员数、未读徽标、空预览这些展示细节一旦派生错，
 * 用户就会看到错误的状态指示。这里补齐既有测试没覆盖的行为。
 */

const msg = (id: string, content: string, createdAt: string, senderId = 1): MessageDTO => ({
  id,
  senderId,
  senderName: 'Alice',
  receiverId: 2,
  type: 'P2P',
  content,
  createdAt,
});

const friend = (id: number, username: string, nickname = '', online = false): UserDTO =>
  ({ id, username, nickname, avatar: null, online, lastOnline: null }) as UserDTO;

const group = (id: number, name: string, memberCount = 0): GroupDTO =>
  ({ id, name, avatar: null, ownerId: 1, memberCount }) as GroupDTO;

describe('buildContacts（补充）', () => {
  it('好友的 online 状态原样透传到联系人（列表绿点的数据源）', () => {
    const result = buildContacts([friend(2, 'amy', '艾米', true), friend(3, 'ben', '', false)], [], 1);
    expect(result[0]?.user?.online).toBe(true);
    expect(result[1]?.user?.online).toBe(false);
  });

  it('群组的 memberCount 原样透传到联系人（群聊规模展示）', () => {
    const result = buildContacts([], [group(7, '项目组', 23)], 1);
    expect(result[0]?.group?.memberCount).toBe(23);
  });

  it('群组名不做回退：空名群组保持空名（与好友昵称回退策略不同）', () => {
    const result = buildContacts([], [group(9, '')], 1);
    expect(result[0]?.name).toBe('');
  });

  it('好友与群都存在时保持「好友在前、群在后」的稳定分区', () => {
    const result = buildContacts(
      [friend(2, 'amy'), friend(3, 'ben')],
      [group(7, '群A'), group(8, '群B')],
      1,
    );
    expect(result.map((c) => c.type)).toEqual(['p2p', 'p2p', 'group', 'group']);
  });

  it('好友与群都为空时得到空联系人列表', () => {
    expect(buildContacts([], [], 1)).toEqual([]);
  });

  it('同一 id 的群与好友可共存，键空间互不冲突', () => {
    const result = buildContacts([friend(7, 'amy')], [group(7, '同名群')], 1);
    expect(result.map((c) => c.key)).toEqual(['p2p:1:7', 'group:7']);
  });

  it('头像字段原样透传（好友与群）', () => {
    const amy: UserDTO = { ...friend(2, 'amy'), avatar: 'https://cdn.example.com/a.png' };
    const result = buildContacts([amy], [group(7, '群', 3)], 1);
    expect(result[0]?.user?.avatar).toBe('https://cdn.example.com/a.png');
    expect(result[1]?.group?.avatar).toBeNull();
  });
});

describe('buildConversations（补充）', () => {
  it('未读 Map 同时驱动多个会话的徽标数，互不串扰', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', 'a', '2026-01-01T00:00:00.000Z')]);
    convMsgs.set('p2p:1:3', [msg('m2', 'b', '2026-01-02T00:00:00.000Z')]);
    convMsgs.set('group:9', [msg('m3', 'c', '2026-01-03T00:00:00.000Z')]);
    const unread = new Map<string, number>([
      ['p2p:1:2', 1],
      ['p2p:1:3', 99],
      ['group:9', 12],
    ]);

    const result = buildConversations(convMsgs, [], unread);

    expect(result.find((c) => c.key === 'p2p:1:2')?.unread).toBe(1);
    expect(result.find((c) => c.key === 'p2p:1:3')?.unread).toBe(99);
    expect(result.find((c) => c.key === 'group:9')?.unread).toBe(12);
  });

  it('未读 Map 里值为 0 的会话展示为 0 而非沿用旧值', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', 'a', '2026-01-01T00:00:00.000Z')]);
    const result = buildConversations(convMsgs, [], new Map([['p2p:1:2', 0]]));
    expect(result[0]?.unread).toBe(0);
  });

  it('最后一条消息内容为空字符串时，会话仍保留且预览为空', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', '', '2026-01-01T00:00:00.000Z')]);
    const result = buildConversations(convMsgs, [], new Map());
    expect(result).toHaveLength(1);
    expect(result[0]?.lastMessage).toBe('');
  });

  it('联系人缺失的会话 type 默认 p2p（不炸、不臆造群）', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', 'hi', '2026-01-01T00:00:00.000Z')]);
    const result = buildConversations(convMsgs, [], new Map());
    expect(result[0]?.type).toBe('p2p');
  });

  it('两条 epoch 秒数字形态的时间戳之间排序仍然正确（历史热缓存）', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('a', [msg('m1', 'older', '1700000000')]);
    convMsgs.set('b', [msg('m2', 'newer', '1700000600')]);
    const result = buildConversations(convMsgs, [], new Map());
    expect(result.map((c) => c.key)).toEqual(['b', 'a']);
  });

  it('最后消息来自不同发送者也用其内容做预览与时间（按位置而非身份）', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [
      msg('m1', '我发的', '2026-01-01T00:00:00.000Z', 1),
      msg('m2', '对方回的', '2026-01-01T00:01:00.000Z', 2),
    ]);
    const result = buildConversations(convMsgs, [], new Map());
    expect(result[0]?.lastMessage).toBe('对方回的');
    expect(result[0]?.lastTime).toBe('2026-01-01T00:01:00.000Z');
  });
});
