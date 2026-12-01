import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it } from 'vitest';
import { AUTH_CHANNEL_NAME } from '../../features/auth/authChannel';
import { REAUTH_KEY, REFRESH_STATE_KEY } from '../../features/auth/authMarkers';
import { LOGOUT_ALL_TEXT } from '../../features/auth/logoutAllText';
import { LOGOUT_TEXT } from '../../features/auth/logoutText';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T073(진입·확인)·FE-T074(결과 처리). 실제 인증 어댑터·앱 레이아웃·내 정보 화면으로 띄운다(인증 세대 1, 회원 7).
// FE-D075·FE-D076·FE-D077.

const ME = '*/api/v1/members/me';
const REVOKE_ALL = '*/api/v1/members/me/sessions/revoke-all';
const LOGOUT = '*/api/v1/auth/logout';
const REFRESH = '*/api/v1/auth/refresh';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const local = () => ({
  memberId: 7,
  accountType: 'LOCAL',
  username: 'tester01',
  email: 'tester@example.com',
  emailVerified: true,
  nickname: '테스터',
  role: 'USER',
  accountStatus: 'ACTIVE',
});
const google = () => ({ ...local(), accountType: 'GOOGLE', username: null });
const LOGIN_SUCCESS = { memberId: 7, role: 'USER', accessTokenExpiresAt: '2026-12-01T10:15:00Z' };
const problem = (status: number, code: string) => () => HttpResponse.json({ status, code }, { status, headers: PROBLEM });

function meSequence(...responses: (() => Response | Promise<Response>)[]) {
  const calls = { count: 0 };
  server.use(
    http.get(ME, () => {
      const next = responses[Math.min(calls.count, responses.length - 1)]!;
      calls.count += 1;
      return next();
    }),
  );
  return calls;
}

/** revoke-all 요청의 CSRF 헤더를 차례로 담는다. 본문은 bodies에 따로 담는다(FE-D080 (1)). */
function onRevokeAll(...responses: (() => Response | Promise<Response>)[]) {
  const seen: (string | null)[] & { bodies: unknown[] } = Object.assign([] as (string | null)[], { bodies: [] as unknown[] });
  server.use(
    http.post(REVOKE_ALL, async ({ request }) => {
      const next = responses[Math.min(seen.length, responses.length - 1)]!;
      seen.push(request.headers.get('X-XSRF-TOKEN'));
      seen.bodies.push(await request.clone().json().catch(() => null));
      return next();
    }),
  );
  return seen;
}

function countLogout() {
  const calls = { count: 0 };
  server.use(
    http.post(LOGOUT, () => {
      calls.count += 1;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  return calls;
}

function renderApp(path: string) {
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(<AppProviders router={router} adapter={adapter} client={apiClient} />);
  return { router, fake, user: userEvent.setup() };
}

const openButton = () => screen.getByRole('button', { name: LOGOUT_ALL_TEXT.open });
const confirmButton = () => screen.getByRole('button', { name: LOGOUT_ALL_TEXT.confirm });
const cancelButton = () => screen.getByRole('button', { name: LOGOUT_ALL_TEXT.cancel });

async function openConfirm(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: LOGOUT_ALL_TEXT.open }));
}

// apiClient는 앱 전체가 쓰는 하나뿐인 Client라 CSRF 무효 표시가 테스트 사이에 남는다. 테스트마다 새 토큰을 쓰고 재발급을 응답한다.
let csrfSeq = 0;
beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  csrfSeq += 1;
  document.cookie = `XSRF-TOKEN=c${csrfSeq}; path=/`;
  server.use(
    http.post(REFRESH, problem(401, 'AUTH_REFRESH_INVALID')),
    http.get('*/api/v1/auth/csrf', () => {
      csrfSeq += 1;
      document.cookie = `XSRF-TOKEN=c${csrfSeq}; path=/`;
      return new HttpResponse(null, { status: 204 });
    }),
  );
});

describe('진입과 확인(FE-T073)', () => {
  it.each([
    ['LOCAL', local],
    ['GOOGLE', google],
  ])('%s 회원의 내 정보 화면에 버튼이 있고 Header 로그아웃 버튼은 1개다', async (_type, body) => {
    meSequence(() => HttpResponse.json(body()));
    renderApp('/app/me');
    const main = await screen.findByRole('main');
    expect(await within(main).findByRole('button', { name: LOGOUT_ALL_TEXT.open })).toBeInTheDocument();
    expect(within(screen.getByRole('banner')).getAllByRole('button', { name: LOGOUT_TEXT.button })).toHaveLength(1);
    expect(within(screen.getByRole('banner')).queryByRole('button', { name: LOGOUT_ALL_TEXT.open })).toBeNull();
  });

  it('누르면 요청 없이 화면 안에 경고와 두 버튼을 보이고 취소에 포커스, 취소하면 닫고 원래 버튼으로 포커스', async () => {
    meSequence(() => HttpResponse.json(local()));
    const seen = onRevokeAll(() => new HttpResponse(null, { status: 204 }));
    const { user } = renderApp('/app/me');
    await openConfirm(user);
    expect(screen.getByText(LOGOUT_ALL_TEXT.warning)).toBeInTheDocument();
    expect(confirmButton()).toBeInTheDocument();
    expect(cancelButton()).toHaveFocus();
    expect(seen).toHaveLength(0);
    await user.click(cancelButton());
    expect(screen.queryByText(LOGOUT_ALL_TEXT.warning)).toBeNull();
    expect(openButton()).toHaveFocus();
    expect(seen).toHaveLength(0);
  });
});

describe('결과 처리(FE-T074)', () => {
  it('204면 /login으로 replace 이동해 안내하고, 다른 탭에 로그아웃을 알리고, /auth/logout은 보내지 않는다', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    meSequence(() => HttpResponse.json(local()));
    const seen = onRevokeAll(() => new HttpResponse(null, { status: 204 }));
    const logout = countLogout();
    const { router, fake, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(router.state.historyAction).toBe('REPLACE');
    expect(await screen.findByText(LOGOUT_ALL_TEXT.signedOutAll)).toBeInTheDocument();
    expect([...seen]).toEqual([`c${csrfSeq}`]);
    expect(seen.bodies).toEqual([{ expectedMemberId: 7 }]);
    expect(fake.posted).toMatchObject([{ type: 'logout' }]);
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
    expect(logout.count).toBe(0);
  });

  it.each([
    ['503 세션 저장소', problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')],
    ['403 CSRF', problem(403, 'AUTH_CSRF_INVALID')],
  ])('%s면 인증을 유지하고 다시 시도 안내, 다시 누르면 보낸다', async (_name, failure) => {
    meSequence(() => HttpResponse.json(local()));
    const seen = onRevokeAll(failure, () => new HttpResponse(null, { status: 204 }));
    const { router, fake, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(LOGOUT_ALL_TEXT.retry);
    expect(router.state.location.pathname).toBe('/app/me');
    expect(screen.getByRole('banner')).toBeInTheDocument();
    expect(fake.posted).toEqual([]);
    await user.click(confirmButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(seen).toHaveLength(2);
  });

  it('전송 뒤 network 오류는 처리 결과 불명: 인증 유지, 자동 재요청·/me 확인 없음, 알림·결과 불명 표시 없음', async () => {
    const me = meSequence(() => HttpResponse.json(local()));
    const seen = onRevokeAll(() => HttpResponse.error());
    const { router, fake, user } = renderApp('/app/me');
    await openConfirm(user);
    const meBefore = me.count;
    await user.click(confirmButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(LOGOUT_ALL_TEXT.unknown);
    expect(router.state.location.pathname).toBe('/app/me');
    expect(seen).toHaveLength(1);
    expect(me.count).toBe(meBefore);
    expect(fake.posted).toEqual([]);
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
  });

  it('401 뒤 Refresh 성공이면 자동 재요청 없이 다시 시도 안내(FE-D047)', async () => {
    meSequence(() => HttpResponse.json(local()), () => HttpResponse.json(local()), problem(401, 'AUTH_UNAUTHENTICATED'));
    server.use(http.post(REFRESH, () => HttpResponse.json(LOGIN_SUCCESS)));
    const seen = onRevokeAll(problem(401, 'AUTH_UNAUTHENTICATED'));
    const { router, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(LOGOUT_ALL_TEXT.retry);
    expect(router.state.location.pathname).toBe('/app/me');
    expect(seen).toHaveLength(1);
  });

  it('401 뒤 Refresh가 일시 장애면 인증을 유지하고 다시 시도 안내(FE-D048 (3))', async () => {
    meSequence(() => HttpResponse.json(local()), () => HttpResponse.json(local()), problem(401, 'AUTH_UNAUTHENTICATED'));
    server.use(http.post(REFRESH, problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')));
    const seen = onRevokeAll(problem(401, 'AUTH_UNAUTHENTICATED'));
    const { router, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(LOGOUT_ALL_TEXT.retry);
    expect(router.state.location.pathname).toBe('/app/me');
    expect(seen).toHaveLength(1);
  });

  it('요청 중 다른 탭 로그아웃으로 세대가 바뀌면 늦게 온 409는 반영하지 않는다(재인증 필요 표시 없음, FE-D080 (2))', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    meSequence(() => HttpResponse.json(local()));
    const seen = onRevokeAll(async () => {
      await gate;
      return problem(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH')();
    });
    const { router, fake, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    await waitFor(() => expect(seen).toHaveLength(1));
    // 409가 오기 전에 다른 탭의 로그아웃 알림으로 세대가 바뀐다(FE-D051 (1))
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'logout', id: crypto.randomUUID(), sender: 'other-tab' }));
    release();
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('로그아웃했습니다.')).toBeInTheDocument();
    expect(sessionStorage.getItem(REAUTH_KEY)).toBeNull();
    expect(screen.queryByText('로그인 상태를 확인할 수 없어 다시 로그인이 필요합니다.')).toBeNull();
  });

  it('409 MEMBER_EXPECTED_MEMBER_MISMATCH면 재인증 필요로 로그인 화면에 가고, 알림·결과 불명 표시·추가 요청이 없다(FE-D080 (2))', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    const me = meSequence(() => HttpResponse.json(local()));
    const seen = onRevokeAll(problem(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH'));
    const logout = countLogout();
    const { router, fake, user } = renderApp('/app/me');
    await openConfirm(user);
    const meBefore = me.count;
    await user.click(confirmButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('로그인 상태를 확인할 수 없어 다시 로그인이 필요합니다.')).toBeInTheDocument();
    expect(seen.bodies).toEqual([{ expectedMemberId: 7 }]);
    expect(fake.posted).toEqual([]);
    expect(sessionStorage.getItem(REAUTH_KEY)).not.toBeNull();
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
    expect(logout.count).toBe(0);
    expect(me.count).toBe(meBefore);
    expect(seen).toHaveLength(1);
  });

  it('401 뒤 Refresh 401이면 기존 세션 상실로 로그인 화면에 만료 안내(FE-D048 (1))', async () => {
    meSequence(() => HttpResponse.json(local()), () => HttpResponse.json(local()), problem(401, 'AUTH_UNAUTHENTICATED'));
    onRevokeAll(problem(401, 'AUTH_UNAUTHENTICATED'));
    const { router, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('로그인이 만료되었습니다. 다시 로그인해 주세요.')).toBeInTheDocument();
    expect(screen.queryByText(LOGOUT_ALL_TEXT.signedOutAll)).toBeNull();
  });

  it('처리 중에는 여러 번 눌러도 1건만 보낸다', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    meSequence(() => HttpResponse.json(local()));
    const seen = onRevokeAll(async () => {
      await gate;
      return new HttpResponse(null, { status: 204 });
    });
    const { router, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    await user.click(confirmButton());
    await user.keyboard('{Enter}');
    expect(confirmButton()).toBeDisabled();
    release();
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(seen).toHaveLength(1);
  });

  it('잠금을 기다리던 다른 요청이 있어도 성공 전환이 먼저다: signedOutAll로 끝나고 알림은 1건(④ 보완 2)', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    meSequence(() => HttpResponse.json(local()), () => HttpResponse.json(local()), problem(401, 'AUTH_UNAUTHENTICATED'));
    onRevokeAll(async () => {
      await gate;
      return new HttpResponse(null, { status: 204 });
    });
    server.use(http.patch(ME, problem(401, 'AUTH_UNAUTHENTICATED')));
    const { router, fake, user } = renderApp('/app/me');
    await openConfirm(user);
    await user.click(confirmButton());
    // revoke-all이 잠금을 쥔 동안 같은 탭의 다른 잠금 요청이 기다린다(인증 쿠키를 바꿀 수 있는 화면 요청, FE-D061).
    let waiting!: Promise<unknown>;
    act(() => {
      waiting = apiClient
        .request({ method: 'patch', path: '/v1/members/me', authScope: 'session', authCookieLock: true, data: { nickname: 'x' } })
        .catch((error: unknown) => error);
    });
    release();
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    await act(async () => {
      await waiting;
    });
    expect(await screen.findByText(LOGOUT_ALL_TEXT.signedOutAll)).toBeInTheDocument();
    expect(fake.posted).toEqual([expect.objectContaining({ type: 'logout' })]);
  });
});
