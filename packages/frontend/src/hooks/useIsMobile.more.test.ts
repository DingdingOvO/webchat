import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { useIsMobile } from './useIsMobile';

/**
 * useIsMobile 的既有测试覆盖了默认断点；这里补自定义断点跨越、
 * 重复 resize 的幂等性、以及多实例互相独立的边界。
 * resize 事件直接在 window 上 dispatch（jsdom 支持）。
 */

function setWidth(px: number) {
  Object.defineProperty(window, 'innerWidth', {
    writable: true,
    configurable: true,
    value: px,
  });
  act(() => {
    window.dispatchEvent(new Event('resize'));
  });
}

beforeEach(() => {
  setWidth(1024);
});

afterEach(() => {
  setWidth(1024);
  cleanup();
});

describe('useIsMobile（补充）', () => {
  it('自定义断点下，resize 从断点上方落到下方会切换为 true', () => {
    setWidth(1200);
    const { result } = renderHook(() => useIsMobile(1000));
    expect(result.current).toBe(false);

    setWidth(999);
    expect(result.current).toBe(true);
  });

  it('自定义断点下，resize 从下方升到上方会切回 false', () => {
    setWidth(500);
    const { result } = renderHook(() => useIsMobile(1000));
    expect(result.current).toBe(true);

    setWidth(1000);
    expect(result.current).toBe(false);
  });

  it('默认断点：767px 是手机、768px 是桌面的分界线', () => {
    setWidth(767);
    const { result } = renderHook(() => useIsMobile());
    expect(result.current).toBe(true);

    setWidth(768);
    expect(result.current).toBe(false);
  });

  it('宽度在断点两侧来回多次，值始终跟得上（不滞留在旧状态）', () => {
    setWidth(1024);
    const { result } = renderHook(() => useIsMobile());

    setWidth(320);
    expect(result.current).toBe(true);
    setWidth(1440);
    expect(result.current).toBe(false);
    setWidth(320);
    expect(result.current).toBe(true);
    setWidth(1920);
    expect(result.current).toBe(false);
  });

  it('宽度不变时重复 resize 不产生虚假变化（幂等）', () => {
    setWidth(1024);
    const { result } = renderHook(() => useIsMobile());
    const before = result.current;
    act(() => {
      window.dispatchEvent(new Event('resize'));
      window.dispatchEvent(new Event('resize'));
    });
    expect(result.current).toBe(before);
    expect(result.current).toBe(false);
  });

  it('初始状态取渲染时（而非挂载前）的窗口宽度', () => {
    setWidth(390);
    const { result } = renderHook(() => useIsMobile());
    expect(result.current).toBe(true);
  });

  it('两个 hook 实例监听同一 window，各自独立更新互不干扰', () => {
    setWidth(1024);
    const a = renderHook(() => useIsMobile(1200));
    const b = renderHook(() => useIsMobile(600));

    // a: 1024 < 1200 → true；b: 1024 >= 600 → false
    expect(a.result.current).toBe(true);
    expect(b.result.current).toBe(false);

    setWidth(800);
    // a: 800 < 1200 → true；b: 800 >= 600 → false
    expect(a.result.current).toBe(true);
    expect(b.result.current).toBe(false);

    setWidth(500);
    // a、b 都小于各自断点
    expect(a.result.current).toBe(true);
    expect(b.result.current).toBe(true);
  });

  it('卸载其中一个实例，另一个仍继续响应 resize', () => {
    setWidth(1024);
    const a = renderHook(() => useIsMobile());
    const b = renderHook(() => useIsMobile());

    a.unmount();

    setWidth(400);
    expect(b.result.current).toBe(true);
  });
});
