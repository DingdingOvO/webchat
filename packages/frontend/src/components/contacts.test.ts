import { describe, expect, it } from 'vitest';
import type { GroupDTO, UserDTO } from '../types';
import { buildContacts } from './conversations';

const user = (id: number, username: string, nickname = ''): UserDTO =>
  ({ id, username, nickname }) as UserDTO;
const group = (id: number, name: string): GroupDTO => ({ id, name }) as GroupDTO;

/**
 * 联系人列表是「消息 tab 会话入口」和「点开聊天」的唯一数据源。
 * 接受好友请求、创建群之后都必须用它重建，否则新朋友/新群要刷新页面才出现。
 * 这里钉住派生规则：会话键规范化、昵称回退、好友在群之前。
 */
describe('buildContacts', () => {
  it('把好友映射为 p2p 联系人，会话键按双方 id 大小规范化', () => {
    const result = buildContacts([user(12, 'bob')], [], 5);
    expect(result).toHaveLength(1);
    expect(result[0]?.key).toBe('p2p:5:12');
    expect(result[0]?.type).toBe('p2p');
    expect(result[0]?.name).toBe('bob');
    expect(result[0]?.user?.id).toBe(12);
  });

  it('自己 id 较大时，会话键仍把较小的 id 放前面', () => {
    const result = buildContacts([user(3, 'alice')], [], 9);
    expect(result[0]?.key).toBe('p2p:3:9');
  });

  it('有昵称时显示昵称，否则回退到用户名', () => {
    expect(buildContacts([user(2, 'amy', '艾米')], [], 1)[0]?.name).toBe('艾米');
    expect(buildContacts([user(2, 'amy')], [], 1)[0]?.name).toBe('amy');
  });

  it('群组映射为 group 联系人，排在好友之后', () => {
    const result = buildContacts([user(2, 'amy')], [group(7, '团队')], 1);
    expect(result.map((c) => c.key)).toEqual(['p2p:1:2', 'group:7']);
    expect(result[1]?.name).toBe('团队');
    expect(result[1]?.group?.id).toBe(7);
  });
});
