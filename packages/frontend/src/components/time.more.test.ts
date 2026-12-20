import { describe, expect, it } from 'vitest';
import { formatTime, toMillis } from './time';

/**
 * 既有测试覆盖常见形态；这里钉住更刁的边界：
 * 跨日/跨年的显示稳定性（formatTime 只关心时刻，不关心日期）、
 * 0 / 负数 epoch（服务器时钟回拨或脏数据）、科学计数法数字（JSON 浮点解析产物）。
 * 跨日/跨年比较选取的日期都落在同一夏令时区间内，避免时区偏移干扰断言。
 */

const fmt = (iso: string) => new Date(Date.parse(iso)).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' });

describe('formatTime 跨日 / 跨年稳定性', () => {
  it('同一时刻在不同日期（跨日）显示完全相同：只显示钟点，不掺入日期', () => {
    expect(formatTime('2026-06-01T10:30:00.000Z')).toBe(fmt('2026-06-01T10:30:00.000Z'));
    expect(formatTime('2026-06-30T10:30:00.000Z')).toBe(formatTime('2026-07-01T10:30:00.000Z'));
  });

  it('同一时刻在不同年份（跨年）显示完全相同', () => {
    expect(formatTime('2025-01-02T09:05:00.000Z')).toBe(formatTime('2026-01-02T09:05:00.000Z'));
  });

  it('钟点不同的两个跨年时刻显示不同（午夜前后可区分）', () => {
    expect(formatTime('2025-12-31T23:59:00.000Z')).not.toBe(formatTime('2026-01-01T00:01:00.000Z'));
  });

  it('输出的总是两位小时两位分钟（HH:mm），跨日不改变形态', () => {
    expect(formatTime('2026-06-01T00:00:00.000Z')).toMatch(/^\d{2}:\d{2}$/);
    expect(formatTime('2026-06-01T23:59:00.000Z')).toMatch(/^\d{2}:\d{2}$/);
  });
});

describe('0 / 负数 epoch', () => {
  it('epoch 0 归一化为 0，formatTime 输出空字符串（无时刻可显示）', () => {
    expect(toMillis(0)).toBe(0);
    expect(formatTime(0)).toBe('');
  });

  it('负数秒同样乘 1000 归一化（不取绝对值）', () => {
    expect(toMillis(-5)).toBe(-5000);
    expect(toMillis('-5')).toBe(-5000);
  });

  it('负数 epoch（1970 前的瞬间）formatTime 仍产出 HH:mm，而不是空串或异常', () => {
    expect(formatTime(-86400)).toMatch(/^\d{2}:\d{2}$/);
    expect(formatTime(-1)).toMatch(/^\d{2}:\d{2}$/);
  });

  it('0 作为字符串输入同样归一化为 0', () => {
    expect(toMillis('0')).toBe(0);
  });
});

describe('科学计数法输入', () => {
  it('科学计数法秒数（< 1e12）按秒乘 1000', () => {
    expect(toMillis(1.7e9)).toBe(1.7e12);
  });

  it('科学计数法字符串可被解析并走秒路径', () => {
    expect(toMillis('1.7e9')).toBe(1.7e12);
    expect(toMillis('1e9')).toBe(1e12);
  });

  it('科学计数法毫秒（>= 1e12）按毫秒原样返回', () => {
    expect(toMillis(1.3e12)).toBe(1.3e12);
    expect(toMillis('1.3e12')).toBe(1.3e12);
    expect(toMillis(1e13)).toBe(1e13);
  });

  it('Infinity / NaN（数字或字符串形态）归一化为 0，不产生 NaN 传染', () => {
    expect(toMillis(Infinity)).toBe(0);
    expect(toMillis(-Infinity)).toBe(0);
    expect(toMillis(NaN)).toBe(0);
    expect(toMillis('Infinity')).toBe(0);
    expect(toMillis('NaN')).toBe(0);
  });
});
