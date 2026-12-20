import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { MessageDTO } from '../types';
import { MessageList } from './MessageList';

/**
 * MessageList 是聊天主视图：分组（同发送者 5 分钟内的消息合并成一组，
 * 时间戳只在组尾出现一次）、空态、群聊发言人头部、自己消息的样式。
 * 这里只从「用户看到什么」出发断言，不关心内部数据结构。
 */

/* jsdom 未实现 scrollIntoView（组件挂载后自动滚底用到），补一个空实现 */
beforeEach(() => {
  Element.prototype.scrollIntoView = vi.fn();
});

afterEach(() => {
  cleanup();
});

const msg = (senderId: number, senderName: string, content: string, createdAt: string): MessageDTO => ({
  id: `m-${senderId}-${createdAt}`,
  senderId,
  senderName,
  receiverId: senderId === 1 ? 2 : 1,
  type: 'P2P',
  content,
  createdAt,
});

/** 用平台自身的 Intl 格式化出 HH:mm 作为期望值，而不是复用被测代码 */
const clock = (iso: string): string => new Date(Date.parse(iso)).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' });

/** 统计渲染出来的时间戳个数：文本里形如 HH:mm 的片段数量 */
const timeTexts = (container: HTMLElement): string[] =>
  (container.textContent?.match(/\d{2}:\d{2}/g) ?? []).slice();

describe('MessageList 空态', () => {
  it('没有任何消息时显示空态标题「还没有消息」与引导文案', () => {
    const { container } = render(<MessageList messages={[]} userId={1} contactType="p2p" />);
    expect(screen.getByText('还没有消息')).toBeTruthy();
    expect(screen.getByText('在下方输入框发送第一条消息，开始这段对话。')).toBeTruthy();
    expect(timeTexts(container)).toHaveLength(0);
  });

  it('emptyIcon 开启时渲染聊天图标，关闭时不渲染', () => {
    const withIcon = render(<MessageList messages={[]} userId={1} contactType="p2p" emptyIcon />);
    expect(withIcon.container.querySelector('svg')).not.toBeNull();
    withIcon.unmount();

    const withoutIcon = render(<MessageList messages={[]} userId={1} contactType="p2p" />);
    expect(withoutIcon.container.querySelector('svg')).toBeNull();
  });
});

describe('MessageList 分组与时间戳', () => {
  it('同一发送者间隔小于 5 分钟的两条消息合并成一组，只显示一个时间戳', () => {
    const { container } = render(
      <MessageList
        messages={[
          msg(2, 'bob', '第一条', '2026-10-02T10:00:00.000Z'),
          msg(2, 'bob', '第二条', '2026-10-02T10:02:00.000Z'),
        ]}
        userId={1}
        contactType="p2p"
      />,
    );
    expect(timeTexts(container)).toHaveLength(1);
  });

  it('组内时间戳取最后一条消息的时间（不是第一条）', () => {
    const t1 = '2026-10-02T10:00:00.000Z';
    const t2 = '2026-10-02T10:04:00.000Z';
    const { container } = render(
      <MessageList
        messages={[msg(2, 'bob', '第一条', t1), msg(2, 'bob', '第二条', t2)]}
        userId={1}
        contactType="p2p"
      />,
    );
    expect(container.textContent).toContain(clock(t2));
    expect(container.textContent).not.toContain(clock(t1));
  });

  it('同一发送者间隔超过 5 分钟时拆成两组，各带一个时间戳', () => {
    const { container } = render(
      <MessageList
        messages={[
          msg(2, 'bob', '早上的消息', '2026-10-02T08:00:00.000Z'),
          msg(2, 'bob', '五分钟后的消息', '2026-10-02T08:06:00.000Z'),
        ]}
        userId={1}
        contactType="p2p"
      />,
    );
    expect(timeTexts(container)).toHaveLength(2);
    expect(screen.getByText('早上的消息')).toBeTruthy();
    expect(screen.getByText('五分钟后的消息')).toBeTruthy();
  });

  it('中途换发送者立即开新组（即使间隔远小于 5 分钟）', () => {
    const { container } = render(
      <MessageList
        messages={[
          msg(1, 'me', '你好', '2026-10-02T10:00:00.000Z'),
          msg(2, 'bob', '嗨', '2026-10-02T10:00:30.000Z'),
          msg(1, 'me', '在吗', '2026-10-02T10:01:00.000Z'),
        ]}
        userId={1}
        contactType="p2p"
      />,
    );
    expect(timeTexts(container)).toHaveLength(3);
  });

  it('时间戳格式为 HH:mm（两位小时、两位分钟）', () => {
    const { container } = render(
      <MessageList messages={[msg(2, 'bob', 'hi', '2026-10-02T01:05:00.000Z')]} userId={1} contactType="p2p" />,
    );
    expect(timeTexts(container)[0]).toMatch(/^\d{2}:\d{2}$/);
  });

  it('epoch 秒形态的历史消息时间同样被格式化为 HH:mm', () => {
    const seconds = '1790909900';
    const { container } = render(
      <MessageList
        messages={[msg(2, 'bob', '历史消息', seconds)]}
        userId={1}
        contactType="p2p"
      />,
    );
    expect(timeTexts(container)[0]).toMatch(/^\d{2}:\d{2}$/);
  });
});

describe('MessageList 发送者身份展示', () => {
  it('群聊中别人的消息显示发送者名字（首字母大写头像 + 名字）', () => {
    render(
      <MessageList
        messages={[msg(2, 'bob', '大家好', '2026-10-02T10:00:00.000Z')]}
        userId={1}
        contactType="group"
      />,
    );
    expect(screen.getByText('bob')).toBeTruthy();
    expect(screen.getByText('B')).toBeTruthy();
  });

  it('群聊中自己的消息不显示发送者名字与头像', () => {
    render(
      <MessageList
        messages={[msg(1, 'me', '我说的', '2026-10-02T10:00:00.000Z')]}
        userId={1}
        contactType="group"
      />,
    );
    expect(screen.getByText('我说的')).toBeTruthy();
    expect(screen.queryByText('me')).toBeNull();
    expect(screen.queryByText('M')).toBeNull();
  });

  it('私聊中即使对方连发多条也不显示发送者头部（头像已表达身份）', () => {
    render(
      <MessageList
        messages={[
          msg(2, 'bob', '在吗', '2026-10-02T10:00:00.000Z'),
          msg(2, 'bob', '睡了吗', '2026-10-02T10:01:00.000Z'),
        ]}
        userId={1}
        contactType="p2p"
      />,
    );
    expect(screen.getByText('在吗')).toBeTruthy();
    expect(screen.queryByText('bob')).toBeNull();
    expect(screen.queryByText('B')).toBeNull();
  });

  it('自己的消息与别人的消息都渲染出内容', () => {
    render(
      <MessageList
        messages={[
          msg(1, 'me', '我这边显示正常', '2026-10-02T10:00:00.000Z'),
          msg(2, 'bob', '我这边也显示正常', '2026-10-02T10:01:00.000Z'),
        ]}
        userId={1}
        contactType="group"
      />,
    );
    expect(screen.getByText('我这边显示正常')).toBeTruthy();
    expect(screen.getByText('我这边也显示正常')).toBeTruthy();
  });

  it('自己的消息分组带 mine 样式类，对方的不带', () => {
    const { container } = render(
      <MessageList
        messages={[
          msg(1, 'me', '我的消息', '2026-10-02T10:00:00.000Z'),
          msg(2, 'bob', '对方消息', '2026-10-02T10:01:00.000Z'),
        ]}
        userId={1}
        contactType="group"
      />,
    );
    const mine = container.querySelectorAll('[class*="msgGroupMine"]');
    const groups = container.querySelectorAll('[class*="msgGroup"]');
    expect(groups.length).toBe(2);
    expect(mine.length).toBe(1);
    expect(mine[0]?.textContent).toContain('我的消息');
  });
});
