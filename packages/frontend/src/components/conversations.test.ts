import { describe, expect, it } from 'vitest';
import type { Contact, MessageDTO } from '../types';
import { buildConversations } from './conversations';

const msg = (id: string, content: string, createdAt: string): MessageDTO => ({
  id,
  senderId: 1,
  senderName: 'Alice',
  receiverId: 2,
  type: 'P2P',
  content,
  createdAt,
});

const contact = (key: string, name: string): Contact => ({
  key,
  type: key.startsWith('group:') ? 'group' : 'p2p',
  name,
});

describe('buildConversations', () => {
  it('空消息表返回空会话列表', () => {
    expect(buildConversations(new Map(), [], new Map())).toEqual([]);
  });

  it('跳过没有任何消息的会话', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', 'hi', '2026-01-01T00:00:00.000Z')]);
    convMsgs.set('p2p:1:3', []);

    const result = buildConversations(convMsgs, [], new Map());

    expect(result).toHaveLength(1);
    expect(result[0]?.key).toBe('p2p:1:2');
  });

  it('用会话里最后一条消息作为预览与时间', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [
      msg('m1', 'earlier', '2026-01-01T00:00:00.000Z'),
      msg('m2', 'latest', '2026-01-02T00:00:00.000Z'),
    ]);

    const result = buildConversations(convMsgs, [], new Map());

    expect(result[0]?.lastMessage).toBe('latest');
    expect(result[0]?.lastTime).toBe('2026-01-02T00:00:00.000Z');
  });

  it('会话按最后消息时间倒序排列（新的在上）', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', 'old', '2026-01-01T00:00:00.000Z')]);
    convMsgs.set('p2p:1:3', [msg('m2', 'new', '2026-01-03T00:00:00.000Z')]);
    convMsgs.set('group:9', [msg('m3', 'mid', '2026-01-02T00:00:00.000Z')]);

    const result = buildConversations(convMsgs, [], new Map());

    expect(result.map((c) => c.key)).toEqual(['p2p:1:3', 'group:9', 'p2p:1:2']);
  });

  it('混合 epoch 秒与 ISO 字符串仍能正确排序', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('a', [msg('m1', 'seconds', 1_700_000_000 as unknown as string)]);
    convMsgs.set('b', [msg('m2', 'iso', '2026-01-02T00:00:00.000Z')]);

    const result = buildConversations(convMsgs, [], new Map());

    expect(result[0]?.key).toBe('b');
  });

  it('联系人名字写入会话，缺失时回退到会话键', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', 'hi', '2026-01-01T00:00:00.000Z')]);
    convMsgs.set('p2p:1:3', [msg('m2', 'yo', '2026-01-02T00:00:00.000Z')]);

    const result = buildConversations(convMsgs, [contact('p2p:1:2', 'Bob')], new Map());

    const withContact = result.find((c) => c.key === 'p2p:1:2');
    const withoutContact = result.find((c) => c.key === 'p2p:1:3');
    expect(withContact?.name).toBe('Bob');
    expect(withoutContact?.name).toBe('p2p:1:3');
  });

  it('未读数从 unreadMap 写入，缺省为 0', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('p2p:1:2', [msg('m1', 'hi', '2026-01-01T00:00:00.000Z')]);
    convMsgs.set('p2p:1:3', [msg('m2', 'yo', '2026-01-02T00:00:00.000Z')]);
    const unread = new Map<string, number>([['p2p:1:2', 5]]);

    const result = buildConversations(convMsgs, [], unread);

    expect(result.find((c) => c.key === 'p2p:1:2')?.unread).toBe(5);
    expect(result.find((c) => c.key === 'p2p:1:3')?.unread).toBe(0);
  });

  it('联系人类型（p2p / group）正确带入会话', () => {
    const convMsgs = new Map<string, MessageDTO[]>();
    convMsgs.set('group:9', [msg('m1', 'hi', '2026-01-01T00:00:00.000Z')]);
    convMsgs.set('p2p:1:2', [msg('m2', 'yo', '2026-01-02T00:00:00.000Z')]);

    const result = buildConversations(
      convMsgs,
      [contact('group:9', 'Team'), contact('p2p:1:2', 'Bob')],
      new Map(),
    );

    expect(result.find((c) => c.key === 'group:9')?.type).toBe('group');
    expect(result.find((c) => c.key === 'p2p:1:2')?.type).toBe('p2p');
  });
});
