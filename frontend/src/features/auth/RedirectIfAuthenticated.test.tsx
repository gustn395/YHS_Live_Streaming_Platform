import { render, screen } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import { AuthContext } from './authContext';
import type { AuthState } from './authState';
import { RedirectIfAuthenticated } from './RedirectIfAuthenticated';

function renderAt(state: AuthState<unknown>, path = '/signup') {
  const router = createMemoryRouter(
    [
      { path: '/signup', element: <RedirectIfAuthenticated><h1>가입 화면</h1></RedirectIfAuthenticated> },
      { path: '/app', element: <h1>내 화면</h1> },
    ],
    { initialEntries: [path] },
  );
  render(
    <AuthContext value={{ state, retry: vi.fn(), reportSessionEnd: vi.fn(() => false), completeLogin: vi.fn(), logout: vi.fn(async () => 'busy' as const), completeSignOutAll: vi.fn(() => false) }}>
      <RouterProvider router={router} />
    </AuthContext>,
  );
  return router;
}

// FE-T050: 인증된 사용자의 가입 화면(FE-D053)
describe('RedirectIfAuthenticated', () => {
  it('인증 상태면 /app으로 replace 이동한다', async () => {
    const router = renderAt({ status: 'authenticated', epoch: 1, principal: { memberId: 7, role: 'USER' } });
    expect(await screen.findByRole('heading', { name: '내 화면' })).toBeInTheDocument();
    expect(router.state.historyAction).toBe('REPLACE');
  });

  it('초기화 중이면 로딩을 보이고 가입 화면을 보이지 않는다', () => {
    renderAt({ status: 'initializing', epoch: 0, initRequestId: 1, initError: null });
    expect(screen.getByRole('status')).toHaveTextContent('로그인 상태를 확인하는 중입니다.');
    expect(screen.queryByRole('heading', { name: '가입 화면' })).not.toBeInTheDocument();
  });

  it.each(['initial', 'sessionLost', 'reauthRequired', 'signedOut'] as const)('미인증(%s)이면 화면을 그대로 보인다', (reason) => {
    renderAt({ status: 'unauthenticated', epoch: 0, reason });
    expect(screen.getByRole('heading', { name: '가입 화면' })).toBeInTheDocument();
  });

  it('초기화 오류여도 화면을 막지 않는다(미인증과 같은 공개 화면)', () => {
    renderAt({ status: 'initializing', epoch: 0, initRequestId: 1, initError: { kind: 'network' } });
    expect(screen.getByRole('heading', { name: '가입 화면' })).toBeInTheDocument();
  });
});
