import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import { AuthContext, type LogoutResult } from './authContext';
import { LogoutButton } from './LogoutButton';

function renderButton(logout: () => Promise<LogoutResult>) {
  const router = createMemoryRouter(
    [
      { path: '/app', element: <LogoutButton /> },
      { path: '/login', element: <h1>로그인</h1> },
    ],
    { initialEntries: ['/app'] },
  );
  render(
    <AuthContext value={{ state: { status: 'authenticated', epoch: 1, principal: {} }, retry: vi.fn(), reportSessionEnd: vi.fn(() => false), completeLogin: vi.fn(), logout, completeSignOutAll: vi.fn(() => false) }}>
      <RouterProvider router={router} />
    </AuthContext>,
  );
  return { router, user: userEvent.setup() };
}

// FE-T049: 로그아웃 버튼(FE-D052)
describe('LogoutButton', () => {
  it('성공(signedOut)하면 /login으로 replace 이동한다', async () => {
    const logout = vi.fn(async () => 'signedOut' as const);
    const { router, user } = renderButton(logout);
    await user.click(screen.getByRole('button', { name: '로그아웃' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(router.state.historyAction).toBe('REPLACE');
    expect(logout).toHaveBeenCalledTimes(1);
  });

  it('실패하면 화면에 머물러 다시 시도 안내를 보이고 버튼을 다시 켠다', async () => {
    const { router, user } = renderButton(vi.fn(async () => 'failed' as const));
    await user.click(screen.getByRole('button', { name: '로그아웃' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('로그아웃하지 못했습니다. 잠시 후 다시 시도해 주세요.');
    expect(router.state.location.pathname).toBe('/app');
    expect(screen.getByRole('button', { name: '로그아웃' })).toBeEnabled();
  });

  it('진행 중에는 버튼이 꺼지고 다시 눌러도 한 번만 실행한다', async () => {
    let release!: (value: LogoutResult) => void;
    const logout = vi.fn(() => new Promise<LogoutResult>((r) => (release = r)));
    const { user } = renderButton(logout);
    const button = screen.getByRole('button', { name: '로그아웃' });
    await user.click(button);
    expect(button).toBeDisabled();
    await user.click(button);
    expect(logout).toHaveBeenCalledTimes(1);
    release('failed');
    await waitFor(() => expect(button).toBeEnabled());
  });
});
