import { act, renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { useIsMobile } from './useIsMobile';

/**
 * 响应式布局完全依赖 useIsMobile 的返回值：桌面显示双栏、手机显示单栏+返回键。
 * 它判断错或 resize 不更新，用户就会在手机看到错位的双栏、或在桌面看到手机版式。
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

afterEach(() => {
  setWidth(1024);
});

describe('useIsMobile', () => {
  it('默认断点 768：桌面宽度返回 false', () => {
    setWidth(1024);
    const { result } = renderHook(() => useIsMobile());
    expect(result.current).toBe(false);
  });

  it('默认断点 768：手机宽度返回 true', () => {
    setWidth(390);
    const { result } = renderHook(() => useIsMobile());
    expect(result.current).toBe(true);
  });

  it('窗口缩窄到断点以下时实时切换为手机', () => {
    setWidth(1024);
    const { result } = renderHook(() => useIsMobile());
    expect(result.current).toBe(false);
    setWidth(500);
    expect(result.current).toBe(true);
  });

  it('窗口放大回断点以上时切回桌面', () => {
    setWidth(500);
    const { result } = renderHook(() => useIsMobile());
    expect(result.current).toBe(true);
    setWidth(1200);
    expect(result.current).toBe(false);
  });

  it('恰好等于断点时算桌面（不含边界）', () => {
    setWidth(768);
    const { result } = renderHook(() => useIsMobile());
    expect(result.current).toBe(false);
  });

  it('支持自定义断点', () => {
    setWidth(900);
    const { result } = renderHook(() => useIsMobile(1000));
    expect(result.current).toBe(true);
  });

  it('卸载后 resize 不再触发更新（监听器已清理）', () => {
    setWidth(1024);
    const { result, unmount } = renderHook(() => useIsMobile());
    unmount();
    // 卸载后再改宽度不应抛错；结果对象保持卸载前的值
    act(() => {
      Object.defineProperty(window, 'innerWidth', { writable: true, configurable: true, value: 400 });
      window.dispatchEvent(new Event('resize'));
    });
    expect(result.current).toBe(false);
  });
});
