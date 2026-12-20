import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import ErrorBoundary from './ErrorBoundary';

/**
 * ErrorBoundary 是应用最外层的兜底：任何子树渲染崩溃都不能白屏，
 * 必须给出可读的错误页，并且「重试」按钮要能真正把 UI 拉回来。
 * 用一个可控的「炸弹子组件」模拟渲染崩溃与恢复。
 */

/** 受控炸弹：boom 为 true 时在 render 阶段抛错 */
function Bomb({ boom, message }: { boom: boolean; message: string }) {
  if (boom) throw new Error(message);
  return <p>一切正常</p>;
}

afterEach(() => {
  cleanup();
});

describe('ErrorBoundary', () => {
  it('children 正常渲染时不做任何拦截，原样展示', () => {
    render(
      <ErrorBoundary>
        <Bomb boom={false} message="不该出现" />
      </ErrorBoundary>,
    );
    expect(screen.getByText('一切正常')).toBeTruthy();
    expect(screen.queryByText('出了点问题')).toBeNull();
    expect(screen.queryByRole('button', { name: '重试' })).toBeNull();
  });

  it('子树渲染抛错时显示错误页标题「出了点问题」', () => {
    render(
      <ErrorBoundary>
        <Bomb boom message="渲染炸了" />
      </ErrorBoundary>,
    );
    expect(screen.getByText('出了点问题')).toBeTruthy();
    expect(screen.queryByText('一切正常')).toBeNull();
  });

  it('错误页展示具体错误信息，帮助定位问题', () => {
    render(
      <ErrorBoundary>
        <Bomb boom message="Cannot read properties of undefined" />
      </ErrorBoundary>,
    );
    expect(screen.getByText('Cannot read properties of undefined')).toBeTruthy();
  });

  it('错误页提供「重试」按钮，点击后恢复正常渲染', () => {
    const { rerender } = render(
      <ErrorBoundary>
        <Bomb boom message="临时故障" />
      </ErrorBoundary>,
    );
    expect(screen.getByText('出了点问题')).toBeTruthy();

    // 故障消失后点击「重试」，边界重置、children 重新渲染
    rerender(
      <ErrorBoundary>
        <Bomb boom={false} message="临时故障" />
      </ErrorBoundary>,
    );
    fireEvent.click(screen.getByRole('button', { name: '重试' }));
    expect(screen.getByText('一切正常')).toBeTruthy();
    expect(screen.queryByText('出了点问题')).toBeNull();
  });

  it('恢复后子树再次抛错，兜底仍然生效（可反复兜住）', () => {
    const { rerender } = render(
      <ErrorBoundary>
        <Bomb boom message="第一次" />
      </ErrorBoundary>,
    );
    rerender(
      <ErrorBoundary>
        <Bomb boom={false} message="第一次" />
      </ErrorBoundary>,
    );
    fireEvent.click(screen.getByRole('button', { name: '重试' }));
    expect(screen.getByText('一切正常')).toBeTruthy();

    // 再次制造崩溃
    rerender(
      <ErrorBoundary>
        <Bomb boom message="第二次" />
      </ErrorBoundary>,
    );
    expect(screen.getByText('出了点问题')).toBeTruthy();
    expect(screen.getByText('第二次')).toBeTruthy();
  });
});
