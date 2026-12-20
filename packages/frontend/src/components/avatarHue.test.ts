import { describe, expect, it } from 'vitest';
import { HUE_COUNT, hueIndex } from './avatarHue';

/**
 * 头像色相把「对象 id」映射到固定 8 色之一。整个 UI 的一致性建立在这两条性质上：
 * 1) 稳定——同一个人在会话列表、联系人列表、消息分组头必须是同一色；
 * 2) 有界——永远落在 0..7，否则 CSS 里没有对应的 hue 类，头像会丢颜色。
 * 这里钉住这两条性质以及边界输入的取模行为。
 */
describe('hueIndex', () => {
  it('同一 id 多次调用结果一致（同一个人在任何位置颜色一致）', () => {
    const first = hueIndex(42);
    expect(hueIndex(42)).toBe(first);
    expect(hueIndex(42)).toBe(first);
    expect(hueIndex('user-42')).toBe(hueIndex('user-42'));
  });

  it('id 为 0 映射到色相 0', () => {
    expect(hueIndex(0)).toBe(0);
  });

  it('负数 id 取绝对值后取模：-1 → 1，-8 → 0，-9 → 1', () => {
    expect(hueIndex(-1)).toBe(1);
    expect(hueIndex(-8)).toBe(0);
    expect(hueIndex(-9)).toBe(1);
  });

  it('大数 id 取模后仍落在 0..7（不会越界）', () => {
    expect(hueIndex(1_000_000_003)).toBe(3);
    expect(hueIndex(Number.MAX_SAFE_INTEGER)).toBeLessThan(HUE_COUNT);
    expect(hueIndex(Number.MAX_SAFE_INTEGER)).toBeGreaterThanOrEqual(0);
  });

  it('0..7 的 id 一一映射到 0..7（取模不变形）', () => {
    for (let i = 0; i < HUE_COUNT; i++) {
      expect(hueIndex(i)).toBe(i);
    }
  });

  it('8 恰好取模回绕到 0', () => {
    expect(hueIndex(8)).toBe(0);
    expect(hueIndex(HUE_COUNT)).toBe(0);
  });

  it('字符串 id 也落在 0..7，且不同字符串可以命中不同色相', () => {
    const results = ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'].map((s) => hueIndex(s));
    for (const r of results) {
      expect(r).toBeGreaterThanOrEqual(0);
      expect(r).toBeLessThan(HUE_COUNT);
    }
    // 至少能区分出一部分字符，否则所有字符串同色、头像颜色失去区分度
    expect(new Set(results).size).toBeGreaterThan(1);
  });

  it('空字符串 id（码点之和为 0）映射到色相 0', () => {
    expect(hueIndex('')).toBe(0);
  });

  it('含多字节字符的字符串 id 仍能稳定取值，不抛错不越界', () => {
    const r = hueIndex('用户甲');
    expect(r).toBeGreaterThanOrEqual(0);
    expect(r).toBeLessThan(HUE_COUNT);
    expect(hueIndex('用户甲')).toBe(r);
  });

  it('数字 id 与其字符串形式视为不同的 id（类型参与判定）', () => {
    // 12 → 4；'12' 的码点和 99 → 3。两者不同是当前约定：id 一律按后端来的类型使用
    expect(hueIndex(12)).toBe(4);
    expect(hueIndex('12')).toBe(3);
  });

  it('连续 id（1..8）覆盖全部 8 个色相，分布均匀可用', () => {
    const covered = new Set<number>();
    for (let id = 1; id <= 8; id++) covered.add(hueIndex(id));
    expect(covered.size).toBe(HUE_COUNT);
  });

  it('一批真实规模的 id 全部命中合法色相', () => {
    for (let id = 1; id <= 500; id++) {
      const r = hueIndex(id);
      expect(Number.isInteger(r)).toBe(true);
      expect(r).toBeGreaterThanOrEqual(0);
      expect(r).toBeLessThan(HUE_COUNT);
    }
  });
});
