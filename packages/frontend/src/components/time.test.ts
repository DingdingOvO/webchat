import { describe, expect, it } from 'vitest';
import { formatTime, toMillis } from './time';

/**
 * 时间归一化是消息排序、会话列表排序、分组头显示的共同基础。
 * 后端历史数据格式混乱（epoch 秒 / 毫秒 / ISO 字符串都可能出现在热缓存里），
 * 一旦归一化出错，整条时间线就会静默错乱。用测试钉死所有输入形态。
 */
describe('toMillis', () => {
  it('null / undefined 归一化为 0', () => {
    expect(toMillis(null)).toBe(0);
    expect(toMillis(undefined)).toBe(0);
  });

  it('10 位 epoch 秒按秒处理', () => {
    expect(toMillis(1_700_000_000)).toBe(1_700_000_000_000);
  });

  it('10 位 epoch 秒的字符串形式按秒处理', () => {
    expect(toMillis('1700000000')).toBe(1_700_000_000_000);
  });

  it('浮点秒按秒处理并保留毫秒精度', () => {
    expect(toMillis(1_790_909_901.969)).toBe(1_790_909_901_969);
  });

  it('13 位 epoch 毫秒按毫秒处理，不再乘 1000', () => {
    expect(toMillis(1_700_000_000_000)).toBe(1_700_000_000_000);
  });

  it('13 位毫秒的字符串形式按毫秒处理', () => {
    expect(toMillis('1700000000000')).toBe(1_700_000_000_000);
  });

  it('ISO-8601 字符串走 Date.parse', () => {
    expect(toMillis('2026-10-02T18:56:23.909Z')).toBe(Date.parse('2026-10-02T18:56:23.909Z'));
  });

  it('非法字符串归一化为 0 而不是 NaN', () => {
    expect(toMillis('not-a-time')).toBe(0);
    expect(toMillis('')).toBe(0);
  });

  it('边界：恰好 1e12 视为毫秒', () => {
    expect(toMillis(1e12)).toBe(1e12);
  });

  it('边界：1e12 - 1 视为秒', () => {
    expect(toMillis(1e12 - 1)).toBe((1e12 - 1) * 1000);
  });
});

describe('formatTime', () => {
  it('空值返回空字符串', () => {
    expect(formatTime(null)).toBe('');
    expect(formatTime(undefined)).toBe('');
    expect(formatTime('')).toBe('');
  });

  it('输出 HH:mm 格式（两位小时与分钟）', () => {
    const formatted = formatTime('2026-10-02T01:05:00.000Z');
    expect(formatted).toMatch(/^\d{2}:\d{2}$/);
  });

  it('epoch 秒输入与 ISO 输入得到相同结果', () => {
    const iso = '2026-10-02T18:56:00.000Z';
    const seconds = Date.parse(iso) / 1000;
    expect(formatTime(seconds)).toBe(formatTime(iso));
  });
});
