import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { AuthContext, type AuthContextValue } from './authContext';
import type { AuthState } from './authState';
import { LOGOUT_ALL_TEXT } from './logoutAllText';
import { LogoutAllSection } from './LogoutAllSection';

// FE-T074: 수동 재시도는 요청을 시작했을 때와 인증 세대·회원이 같을 때만 보낸다(FE-D076 (4)).
// 내 정보 화면은 주체가 바뀌면 이 영역을 새로 만들지만(FE-D057 (1)), 영역 자체도 보내기 전에 다시 확인한다.

const authed = (epoch: number, memberId: number): AuthState<unknown> => ({ status: 'authenticated', epoch, principal: { memberId, role: 'USER' } });

function contextValue(state: AuthState<unknown>, completeSignOutAll = vi.fn(() => false)): AuthContextValue {
  return {
    state,
    retry: vi.fn(),
    completeLogin: vi.fn(() => false),
    logout: vi.fn(async () => 'busy' as const),
    reportSessionEnd: vi.fn(() => false),
    completeSignOutAll,
  };
}

function setup() {
  const request = vi.fn((): Promise<unknown> => Promise.reject(new ApiError({ kind: 'http', status: 503, problem: { code: 'AUTH_SESSION_STORE_UNAVAILABLE', fieldErrors: [] } })));
  const client = { request, attachAuthBridge: vi.fn() } as unknown as ApiClient;
  let current = contextValue(authed(1, 7));
  const router = createMemoryRouter([{ path: '/', element: <LogoutAllSection client={client} /> }]);
  const view = render(
    <AuthContext value={current}>
      <RouterProvider router={router} />
    </AuthContext>,
  );
  const rerender = (state: AuthState<unknown>) => {
    current = contextValue(state);
    view.rerender(
      <AuthContext value={current}>
        <RouterProvider router={router} />
      </AuthContext>,
    );
  };
  return { request, rerender, user: userEvent.setup() };
}

async function failOnce(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.open }));
  await user.click(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.confirm }));
  expect(await screen.findByRole('alert')).toHaveTextContent(LOGOUT_ALL_TEXT.retry);
}

describe('LogoutAllSection 재시도 조건', () => {
  it('같은 세대·회원이면 다시 보낸다', async () => {
    const { request, user } = setup();
    await failOnce(user);
    await user.click(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.confirm }));
    expect(request).toHaveBeenCalledTimes(2);
  });

  it.each([
    ['세대가 바뀌면', authed(3, 7)],
    ['회원이 바뀌면', authed(1, 8)],
  ])('%s 보내지 않고 이전 안내와 확인 영역을 닫는다', async (_name, next) => {
    const { request, rerender, user } = setup();
    await failOnce(user);
    rerender(next);
    await user.click(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.confirm }));
    expect(request).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByText(LOGOUT_ALL_TEXT.warning)).toBeNull();
    expect(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.open })).toBeInTheDocument();
  });

  it('인증 상태가 아니면 보내지 않는다', async () => {
    const { request, rerender, user } = setup();
    await failOnce(user);
    rerender({ status: 'unauthenticated', epoch: 2, reason: 'sessionLost' });
    await user.click(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.confirm }));
    expect(request).toHaveBeenCalledTimes(1);
  });
});
