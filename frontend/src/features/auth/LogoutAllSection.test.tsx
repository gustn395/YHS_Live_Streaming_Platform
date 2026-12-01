import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import type { ApiRequest } from '../../shared/api/requestOptions';
import { AuthContext, type AuthContextValue } from './authContext';
import type { AuthState, ReportedSessionEnd } from './authState';
import { LOGOUT_ALL_TEXT } from './logoutAllText';
import { LogoutAllSection } from './LogoutAllSection';

// FE-T074: 수동 재시도는 요청을 시작했을 때와 인증 세대·회원이 같을 때만 보낸다(FE-D076 (4)).
// 내 정보 화면은 주체가 바뀌면 이 영역을 새로 만들지만(FE-D057 (1)), 영역 자체도 보내기 전에 다시 확인한다.
// FE-13(FE-D080): 화면이 확인한 회원 ID를 expectedMemberId로 보내고, 409 불일치면 시작 세대로 재인증 필요를 보고한다.

const authed = (epoch: number, memberId: number): AuthState<unknown> => ({ status: 'authenticated', epoch, principal: { memberId, role: 'USER' } });
const SERVICE_UNAVAILABLE = () => new ApiError({ kind: 'http', status: 503, problem: { code: 'AUTH_SESSION_STORE_UNAVAILABLE', fieldErrors: [] } });
const MISMATCH = () => new ApiError({ kind: 'http', status: 409, problem: { code: 'MEMBER_EXPECTED_MEMBER_MISMATCH', fieldErrors: [] } });

function contextValue(state: AuthState<unknown>, reportSessionEnd: (epoch: number, reason: ReportedSessionEnd) => boolean): AuthContextValue {
  return {
    state,
    retry: vi.fn(),
    completeLogin: vi.fn(() => false),
    logout: vi.fn(async () => 'busy' as const),
    reportSessionEnd,
    completeSignOutAll: vi.fn(() => false),
  };
}

interface SetupOptions {
  owner?: { epoch: number; memberId: number };
  auth?: AuthState<unknown>;
  failure?: () => ApiError;
}

function setup({ owner = { epoch: 1, memberId: 7 }, auth = authed(1, 7), failure = SERVICE_UNAVAILABLE }: SetupOptions = {}) {
  const request = vi.fn<(request: ApiRequest) => Promise<unknown>>(() => Promise.reject(failure()));
  const client = { request, attachAuthBridge: vi.fn() } as unknown as ApiClient;
  const reportSessionEnd = vi.fn<(epoch: number, reason: ReportedSessionEnd) => boolean>(() => true);
  let current = contextValue(auth, reportSessionEnd);
  const router = createMemoryRouter([{ path: '/', element: <LogoutAllSection client={client} owner={owner} /> }]);
  const view = render(
    <AuthContext value={current}>
      <RouterProvider router={router} />
    </AuthContext>,
  );
  const rerender = (state: AuthState<unknown>) => {
    current = contextValue(state, reportSessionEnd);
    view.rerender(
      <AuthContext value={current}>
        <RouterProvider router={router} />
      </AuthContext>,
    );
  };
  return { request, reportSessionEnd, rerender, user: userEvent.setup() };
}

async function confirm(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.open }));
  await user.click(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.confirm }));
}

async function failOnce(user: ReturnType<typeof userEvent.setup>) {
  await confirm(user);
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

describe('LogoutAllSection 예상 memberId(FE-D080)', () => {
  it('화면이 확인한 회원 ID를 본문 expectedMemberId로 보낸다', async () => {
    const { request, user } = setup({ owner: { epoch: 1, memberId: 7 }, auth: authed(1, 7) });
    await failOnce(user);
    expect(request).toHaveBeenCalledTimes(1);
    expect(request.mock.calls[0]?.[0]).toMatchObject({ path: '/v1/members/me/sessions/revoke-all', data: { expectedMemberId: 7 } });
  });

  it.each([
    ['화면 회원과 인증 회원이 다르면', { epoch: 1, memberId: 7 }, authed(1, 8)],
    ['화면 세대와 인증 세대가 다르면', { epoch: 1, memberId: 7 }, authed(2, 7)],
  ])('%s 보내지 않고 처음 상태로 돌아간다', async (_name, owner, auth) => {
    const { request, user } = setup({ owner, auth });
    await confirm(user);
    expect(request).not.toHaveBeenCalled();
    expect(screen.queryByText(LOGOUT_ALL_TEXT.warning)).toBeNull();
    expect(screen.getByRole('button', { name: LOGOUT_ALL_TEXT.open })).toBeInTheDocument();
  });

  it('409 불일치면 시작 세대로 재인증 필요를 한 번 보고하고 안내·재요청을 하지 않는다', async () => {
    const { request, reportSessionEnd, user } = setup({ failure: MISMATCH });
    await confirm(user);
    await vi.waitFor(() => expect(reportSessionEnd).toHaveBeenCalledTimes(1));
    expect(reportSessionEnd).toHaveBeenCalledWith(1, 'reauthRequired');
    expect(request).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
