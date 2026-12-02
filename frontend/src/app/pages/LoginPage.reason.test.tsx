import { render, screen } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import { AuthContext } from '../../features/auth/authContext';
import type { UnauthenticatedReason } from '../../features/auth/authState';
import { LoginPage } from './LoginPage';

function renderWithReason(reason: UnauthenticatedReason) {
  const router = createMemoryRouter([{ path: '/login', element: <LoginPage /> }], { initialEntries: ['/login'] });
  render(
    <AuthContext value={{ state: { status: 'unauthenticated', epoch: 2, reason }, retry: vi.fn(), reportSessionEnd: vi.fn(() => false), completeLogin: vi.fn(), logout: vi.fn(async () => 'busy' as const), completeSignOutAll: vi.fn(() => false) }}>
      <RouterProvider router={router} />
    </AuthContext>,
  );
}

// FE-T051: 로그인 화면의 사유별 안내(FE-D048·FE-D049·FE-D052)
describe('로그인 화면 사유 안내', () => {
  it.each<[UnauthenticatedReason, string]>([
    ['signedOut', '로그아웃했습니다.'],
    ['signedOutAll', '모든 기기에서 로그아웃했습니다.'],
    ['withdrawn', '회원 탈퇴가 완료되었습니다.'],
    ['reauthRequired', '로그인 상태를 확인할 수 없어 다시 로그인이 필요합니다.'],
    ['accountDisabled', '사용할 수 없는 계정입니다.'],
    ['sessionLost', '로그인이 만료되었습니다. 다시 로그인해 주세요.'],
  ])('%s → 안내 문구', (reason, text) => {
    renderWithReason(reason);
    expect(screen.getByRole('status')).toHaveTextContent(text);
  });

  it('처음 방문(initial)은 안내가 없다', () => {
    renderWithReason('initial');
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });
});
