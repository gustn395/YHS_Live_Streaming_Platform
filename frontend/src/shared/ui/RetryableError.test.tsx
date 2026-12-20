import { createRef } from 'react';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { RetryableError } from './RetryableError';

// RF-F36: 오류 + "다시 시도" UI. 기존 화면의 DOM(role="alert" 안의 문구·버튼)과 포커스·busy 동작을 그대로 낸다.
describe('RetryableError', () => {
  it('alert 안에 문구와 다시 시도 버튼을 두고, 누르면 onRetry를 부른다', async () => {
    const onRetry = vi.fn();
    render(<RetryableError message="불러오지 못했습니다" retryLabel="다시 시도" onRetry={onRetry} className="btn" />);

    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('불러오지 못했습니다');
    const button = screen.getByRole('button', { name: '다시 시도' });
    expect(alert).toContainElement(button);
    expect(button).toHaveAttribute('type', 'button');
    expect(button).toHaveClass('btn');
    expect(button).not.toHaveAttribute('aria-disabled');

    await userEvent.click(button);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it('retryRef로 버튼에 포커스를 옮길 수 있다', () => {
    const ref = createRef<HTMLButtonElement>();
    render(<RetryableError message="m" retryLabel="다시 시도" onRetry={() => {}} retryRef={ref} />);
    expect(ref.current).toBe(screen.getByRole('button', { name: '다시 시도' }));
  });

  it('busy면 disabled 대신 aria-disabled로 포커스를 지키고 누름을 무시한다', async () => {
    const onRetry = vi.fn();
    const { rerender } = render(<RetryableError message="m" retryLabel="다시 시도" onRetry={onRetry} busy />);
    const button = screen.getByRole('button', { name: '다시 시도' });
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(button).not.toBeDisabled();
    await userEvent.click(button);
    expect(onRetry).not.toHaveBeenCalled();

    rerender(<RetryableError message="m" retryLabel="다시 시도" onRetry={onRetry} busy={false} />);
    expect(button).toHaveAttribute('aria-disabled', 'false');
    await userEvent.click(button);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });
});
