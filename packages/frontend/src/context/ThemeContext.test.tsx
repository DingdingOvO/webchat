import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import React from 'react';
import { ThemeProvider, useTheme } from './ThemeContext';

/**
 * 主题切换影响全站配色：data-theme 属性驱动 CSS 变量。
 * 这里钉住三件事：默认行为（跟随系统、jsdom 下系统为浅色）、
 * 显式切换后 resolved 与 <html data-theme> 立即跟随、选择持久化到 localStorage。
 */

const wrapper = ({ children }: { children: React.ReactNode }) => <ThemeProvider>{children}</ThemeProvider>;

beforeEach(() => {
  localStorage.clear();
  delete document.documentElement.dataset.theme;
});

afterEach(() => {
  cleanup();
});

describe('ThemeProvider 默认行为', () => {
  it('无持久化时默认选择是 system', () => {
    const { result } = renderHook(() => useTheme(), { wrapper });
    expect(result.current.choice).toBe('system');
  });

  it('system 选择在浅色环境下解析为 light', () => {
    const { result } = renderHook(() => useTheme(), { wrapper });
    expect(result.current.resolved).toBe('light');
  });

  it('挂载后 <html data-theme> 反映解析结果（默认 light）', () => {
    renderHook(() => useTheme(), { wrapper });
    expect(document.documentElement.dataset.theme).toBe('light');
  });

  it('useTheme 在 Provider 外使用会抛错（防呆约定）', () => {
    expect(() => renderHook(() => useTheme())).toThrow();
  });
});

describe('ThemeContext 持久化', () => {
  it('setChoice 的选择写入 localStorage（下次打开仍生效）', () => {
    const { result } = renderHook(() => useTheme(), { wrapper });
    act(() => result.current.setChoice('dark'));
    expect(localStorage.getItem('webchat.theme')).toBe('dark');
  });

  it('重新挂载时读取 localStorage 里的持久化选择', () => {
    localStorage.setItem('webchat.theme', 'dark');
    const { result } = renderHook(() => useTheme(), { wrapper });
    expect(result.current.choice).toBe('dark');
    expect(result.current.resolved).toBe('dark');
    expect(document.documentElement.dataset.theme).toBe('dark');
  });

  it('localStorage 中是非法值时回退到 system（脏数据不炸）', () => {
    localStorage.setItem('webchat.theme', 'neon-pink');
    const { result } = renderHook(() => useTheme(), { wrapper });
    expect(result.current.choice).toBe('system');
    expect(result.current.resolved).toBe('light');
  });
});

describe('ThemeContext 切换', () => {
  it('setChoice("dark") 后 resolved 与 <html data-theme> 同步变深色', () => {
    const { result } = renderHook(() => useTheme(), { wrapper });
    act(() => result.current.setChoice('dark'));
    expect(result.current.resolved).toBe('dark');
    expect(document.documentElement.dataset.theme).toBe('dark');
  });

  it('setChoice("light") 后回到浅色，data-theme 跟随', () => {
    localStorage.setItem('webchat.theme', 'dark');
    const { result } = renderHook(() => useTheme(), { wrapper });
    expect(result.current.resolved).toBe('dark');
    act(() => result.current.setChoice('light'));
    expect(result.current.resolved).toBe('light');
    expect(document.documentElement.dataset.theme).toBe('light');
  });

  it('toggle 在浅色时切到深色并持久化', () => {
    const { result } = renderHook(() => useTheme(), { wrapper });
    act(() => result.current.toggle());
    expect(result.current.resolved).toBe('dark');
    expect(result.current.choice).toBe('dark');
    expect(localStorage.getItem('webchat.theme')).toBe('dark');
  });

  it('toggle 两次回到浅色（来回切换可用）', () => {
    const { result } = renderHook(() => useTheme(), { wrapper });
    act(() => result.current.toggle());
    act(() => result.current.toggle());
    expect(result.current.resolved).toBe('light');
    expect(localStorage.getItem('webchat.theme')).toBe('light');
  });

  it('system 选择（浅色环境）下 toggle 落到深色并离开 system', () => {
    const { result } = renderHook(() => useTheme(), { wrapper });
    expect(result.current.choice).toBe('system');
    act(() => result.current.toggle());
    expect(result.current.choice).toBe('dark');
  });
});
