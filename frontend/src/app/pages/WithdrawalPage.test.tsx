import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AUTH_CHANNEL_NAME } from '../../features/auth/authChannel';
import { REAUTH_KEY, REFRESH_STATE_KEY } from '../../features/auth/authMarkers';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { WITHDRAWAL_TEXT } from '../../features/withdrawal/withdrawalText';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T075(진입·확인)·FE-T076(GOOGLE 탈퇴 OTP)·FE-T077(요청 계약·결과 처리). 실제 인증 어댑터·앱 레이아웃·라우터로 띄운다
// (인증 세대 1, 회원 7). FE-D081~FE-D084와 ④ 보완(결과 불명 문구 구분, 메모리 전용 입력, 이전 세대 발급 응답 무시, 이동은 가드 한 곳).

const ME = '*/api/v1/members/me';
const WITHDRAWAL = '*/api/v1/members/me/withdrawal';
const WITHDRAWAL_OTP = '*/api/v1/members/me/withdrawal/otp';
const LOGOUT = '*/api/v1/auth/logout';
const REFRESH = '*/api/v1/auth/refresh';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const PASSWORD = 'current pass 1234';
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
const LOGIN_SUCCESS = { memberId: 7, role: 'USER', accessTokenExpiresAt: '2026-12-02T10:15:00Z' };
const problem = (status: number, code: string, headers: Record<string, string> = {}) => () =>
  HttpResponse.json({ status, code }, { status, headers: { ...PROBLEM, ...headers } });
const noContent = () => new HttpResponse(null, { status: 204 });
const issued = () => HttpResponse.json({ otpExpiresAt: new Date(Date.now() + 5 * 60_000).toISOString() }, { status: 202 });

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

/** 요청 본문을 차례로 담는다. */
function onPost(path: string, ...responses: (() => Response | Promise<Response>)[]) {
  const bodies: unknown[] = [];
  server.use(
    http.post(path, async ({ request }) => {
      const next = responses[Math.min(bodies.length, responses.length - 1)]!;
      bodies.push(await request.clone().json().catch(() => null));
      return next();
    }),
  );
  return bodies;
}

function countLogout() {
  const calls = { count: 0 };
  server.use(
    http.post(LOGOUT, () => {
      calls.count += 1;
      return noContent();
    }),
  );
  return calls;
}

function renderApp(path: string, userOptions: Parameters<typeof userEvent.setup>[0] = {}) {
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  const navigations: string[] = [];
  router.subscribe((s) => navigations.push(s.location.pathname + s.location.search));
  render(<AppProviders router={router} adapter={adapter} client={apiClient} />);
  return { router, fake, navigations, user: userEvent.setup(userOptions) };
}

const agree = () => screen.getByRole('checkbox', { name: WITHDRAWAL_TEXT.agree });
const passwordInput = () => screen.getByLabelText(WITHDRAWAL_TEXT.passwordLabel);
const otpInput = () => screen.getByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel });
const submitButton = () => screen.getByRole('button', { name: WITHDRAWAL_TEXT.submit });
const issueButton = () => screen.getByRole('button', { name: WITHDRAWAL_TEXT.issueOtp });

async function fillLocal(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
  await user.type(passwordInput(), PASSWORD);
}

async function issueAndFill(user: ReturnType<typeof userEvent.setup>, code = '0420') {
  await user.click(await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
  await user.click(issueButton());
  await user.type(await screen.findByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel }), code);
}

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
      return noContent();
    }),
  );
});

describe('진입과 확인(FE-T075)', () => {
  it.each([
    ['LOCAL', local],
    ['GOOGLE', google],
  ])('%s 회원의 내 정보 화면 링크로 탈퇴 화면에 간다', async (_type, body) => {
    meSequence(() => HttpResponse.json(body()));
    const { router, user } = renderApp('/app/me');
    const main = await screen.findByRole('main');
    await user.click(await within(main).findByRole('link', { name: WITHDRAWAL_TEXT.link }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/me/withdrawal'));
    expect(await screen.findByRole('heading', { name: WITHDRAWAL_TEXT.title })).toBeInTheDocument();
  });

  it('LOCAL: 경고 문구를 보이고, 체크박스와 현재 비밀번호를 모두 채워야 요청한다(브라우저 대화상자 없음)', async () => {
    meSequence(() => HttpResponse.json(local()));
    const bodies = onPost(WITHDRAWAL, noContent);
    const { user } = renderApp('/app/me/withdrawal');
    await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree });
    for (const line of WITHDRAWAL_TEXT.warnings) expect(screen.getByText(line)).toBeInTheDocument();
    expect(submitButton()).toBeDisabled();
    await user.type(passwordInput(), PASSWORD);
    expect(submitButton()).toBeDisabled();
    await user.click(agree());
    expect(submitButton()).toBeEnabled();
    await user.click(agree());
    expect(submitButton()).toBeDisabled();
    expect(bodies).toEqual([]);
    expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
  });

  it('현재 비밀번호가 규칙(10~30자)에 맞지 않으면 보내지 않는다(FE-D067 (3))', async () => {
    meSequence(() => HttpResponse.json(local()));
    const bodies = onPost(WITHDRAWAL, noContent);
    const { user } = renderApp('/app/me/withdrawal');
    await user.click(await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    await user.type(passwordInput(), 'short');
    await user.click(submitButton());
    expect(await screen.findByText(/10~30자/)).toBeInTheDocument();
    // 오류 요약(role=alert)과 첫 오류 칸 포커스(FE-D028, CodeRabbit CR-1)
    expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.fieldSummary);
    expect(passwordInput()).toHaveFocus();
    expect(bodies).toEqual([]);
  });

  it('GOOGLE: 비밀번호 칸 없이 인증 번호 받기만 있고, 발급 전에는 탈퇴 요청을 보낼 수 없다', async () => {
    meSequence(() => HttpResponse.json(google()));
    const { user } = renderApp('/app/me/withdrawal');
    await user.click(await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    expect(screen.queryByLabelText(WITHDRAWAL_TEXT.passwordLabel)).toBeNull();
    expect(issueButton()).toBeInTheDocument();
    expect(submitButton()).toBeDisabled();
  });

  it('GOOGLE: 동의 체크 전에는 인증 번호 받기가 꺼져 있다(FE-D086 (1))', async () => {
    meSequence(() => HttpResponse.json(google()));
    const issues = onPost(WITHDRAWAL_OTP, issued);
    const { user } = renderApp('/app/me/withdrawal');
    await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree });
    expect(issueButton()).toBeDisabled();
    await user.click(agree());
    expect(issueButton()).toBeEnabled();
    expect(issues).toEqual([]);
  });
});

describe('LOCAL 결과 처리(FE-T077)', () => {
  it('204면 가드가 from 없이 /login으로 한 번 replace 이동해 완료를 안내하고, 다른 탭에 알리고, /auth/logout은 보내지 않는다', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    meSequence(() => HttpResponse.json(local()));
    const bodies = onPost(WITHDRAWAL, noContent);
    const logout = countLogout();
    const { router, fake, navigations, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    const before = navigations.length;
    await user.click(submitButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(router.state.location.search).toBe('');
    expect(router.state.historyAction).toBe('REPLACE');
    expect(navigations.slice(before)).toEqual(['/login']);
    expect(await screen.findByText(WITHDRAWAL_TEXT.done)).toBeInTheDocument();
    expect(bodies).toEqual([{ password: PASSWORD, expectedMemberId: 7 }]);
    expect(fake.posted).toMatchObject([{ type: 'logout' }]);
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
    expect(logout.count).toBe(0);
  });

  it('진행 중 여러 번 눌러도 요청은 1건', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    meSequence(() => HttpResponse.json(local()));
    const bodies = onPost(WITHDRAWAL, async () => {
      await gate;
      return noContent();
    });
    const { router, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    await user.click(submitButton());
    await user.keyboard('{Enter}');
    release();
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(bodies).toHaveLength(1);
  });

  it('400 현재 비밀번호 불일치면 그 칸을 비우고 포커스, 인증 유지', async () => {
    meSequence(() => HttpResponse.json(local()));
    onPost(WITHDRAWAL, problem(400, 'MEMBER_CURRENT_PASSWORD_MISMATCH'));
    const { router, fake, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    expect(await screen.findByText(WITHDRAWAL_TEXT.passwordMismatch)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.fieldSummary);
    expect(passwordInput()).toHaveValue('');
    expect(passwordInput()).toHaveFocus();
    expect(router.state.location.pathname).toBe('/app/me/withdrawal');
    expect(fake.posted).toEqual([]);
  });

  it('429 비밀번호 확인 차단은 Retry-After 분을 안내한다', async () => {
    meSequence(() => HttpResponse.json(local()));
    onPost(WITHDRAWAL, problem(429, 'MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED', { 'Retry-After': '601' }));
    const { user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    expect(await screen.findByText(WITHDRAWAL_TEXT.tooManyWithTime(11))).toBeInTheDocument();
  });

  it('409 마지막 ADMIN은 실제 사유를 안내한다', async () => {
    meSequence(() => HttpResponse.json(local()));
    onPost(WITHDRAWAL, problem(409, 'MEMBER_LAST_ADMIN_PROTECTED'));
    const { router, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.lastAdmin);
    expect(router.state.location.pathname).toBe('/app/me/withdrawal');
  });

  it('401 뒤 Refresh가 성공해도 탈퇴 요청을 자동으로 다시 보내지 않고 다시 시도 안내(FE-D082 (2))', async () => {
    meSequence(() => HttpResponse.json(local()), () => HttpResponse.json(local()), problem(401, 'AUTH_UNAUTHENTICATED'));
    server.use(http.post(REFRESH, () => HttpResponse.json(LOGIN_SUCCESS)));
    const bodies = onPost(WITHDRAWAL, problem(401, 'AUTH_UNAUTHENTICATED'));
    const { router, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.retry);
    expect(router.state.location.pathname).toBe('/app/me/withdrawal');
    expect(bodies).toHaveLength(1);
  });

  it('401 뒤 Refresh 401이면 이 화면은 안내하지 않고 세션 상실 로그인 안내를 따른다', async () => {
    // 복구는 /me를 먼저 확인한다: 세 번째 /me(복구 확인)가 401이어야 Refresh로 간다(모든 기기 로그아웃 테스트와 같은 준비)
    meSequence(() => HttpResponse.json(local()), () => HttpResponse.json(local()), problem(401, 'AUTH_UNAUTHENTICATED'));
    const bodies = onPost(WITHDRAWAL, problem(401, 'AUTH_UNAUTHENTICATED'));
    const { router, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('로그인이 만료되었습니다. 다시 로그인해 주세요.')).toBeInTheDocument();
    expect(bodies).toHaveLength(1);
  });

  it('409 예상 memberId 불일치면 요청 시작 세대로 재인증 필요, 알림·추가 요청 없음(FE-D082 (3))', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    const me = meSequence(() => HttpResponse.json(local()));
    const bodies = onPost(WITHDRAWAL, problem(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH'));
    const logout = countLogout();
    const { router, fake, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    const meBefore = me.count;
    await user.click(submitButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('로그인 상태를 확인할 수 없어 다시 로그인이 필요합니다.')).toBeInTheDocument();
    expect(bodies).toEqual([{ password: PASSWORD, expectedMemberId: 7 }]);
    expect(fake.posted).toEqual([]);
    expect(sessionStorage.getItem(REAUTH_KEY)).not.toBeNull();
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
    expect(logout.count).toBe(0);
    expect(me.count).toBe(meBefore);
  });

  it('전송 뒤 network 오류는 탈퇴 결과 불명: 인증 유지, 비밀번호 칸 비움, 자동 재요청·/me 확인·알림 없음', async () => {
    const me = meSequence(() => HttpResponse.json(local()));
    const bodies = onPost(WITHDRAWAL, () => HttpResponse.error());
    const { router, fake, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    const meBefore = me.count;
    await user.click(submitButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.unknown);
    expect(passwordInput()).toHaveValue('');
    expect(router.state.location.pathname).toBe('/app/me/withdrawal');
    expect(bodies).toHaveLength(1);
    expect(me.count).toBe(meBefore);
    expect(fake.posted).toEqual([]);
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
  });

  it('입력한 비밀번호는 저장소·history에 남지 않고, 화면을 떠났다 돌아오면 비어 있다(④ 보완 2)', async () => {
    meSequence(() => HttpResponse.json(local()));
    const { router, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    const stored = JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }) + JSON.stringify(window.history.state);
    expect(stored).not.toContain(PASSWORD);
    expect(JSON.stringify(router.state.location.state)).not.toContain(PASSWORD);
    await act(async () => {
      await router.navigate('/app/me');
    });
    await act(async () => {
      await router.navigate('/app/me/withdrawal');
    });
    expect(await screen.findByLabelText(WITHDRAWAL_TEXT.passwordLabel)).toHaveValue('');
    expect(agree()).not.toBeChecked();
  });

  it('다른 탭 로그인으로 인증 주체가 바뀌면 입력을 지운다(④ 보완 2)', async () => {
    meSequence(() => HttpResponse.json(local()), () => HttpResponse.json(local()), () => HttpResponse.json({ ...local(), memberId: 8 }));
    server.use(http.post(REFRESH, () => HttpResponse.json({ ...LOGIN_SUCCESS, memberId: 8 })));
    const { fake, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'login', id: crypto.randomUUID(), sender: 'other-tab' }));
    await waitFor(() => expect(screen.queryByDisplayValue(PASSWORD)).toBeNull());
  });
});

describe('GOOGLE 탈퇴 OTP(FE-T076)', () => {
  it('발급 → 입력·남은 시간·재발급 대기 → OTP로 탈퇴 204', async () => {
    meSequence(() => HttpResponse.json(google()));
    const issues = onPost(WITHDRAWAL_OTP, issued);
    const bodies = onPost(WITHDRAWAL, noContent);
    const { router, user } = renderApp('/app/me/withdrawal');
    await issueAndFill(user, '0420');
    expect(issues).toEqual([{ expectedMemberId: 7 }]);
    expect(screen.getByText(WITHDRAWAL_TEXT.issued)).toBeInTheDocument();
    expect(screen.getByText(/남은 시간 \d:\d{2}/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /초 뒤 다시 받기/ })).toBeDisabled();
    await user.click(submitButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(bodies).toEqual([{ otp: '0420', expectedMemberId: 7 }]);
    expect(await screen.findByText(WITHDRAWAL_TEXT.done)).toBeInTheDocument();
  });

  it('OTP 불일치면 입력만 비우고 발급 상태를 유지한다', async () => {
    meSequence(() => HttpResponse.json(google()));
    onPost(WITHDRAWAL_OTP, issued);
    onPost(WITHDRAWAL, problem(400, 'MEMBER_WITHDRAWAL_OTP_MISMATCH'));
    const { user } = renderApp('/app/me/withdrawal');
    await issueAndFill(user, '1111');
    await user.click(submitButton());
    expect(await screen.findByText(WITHDRAWAL_TEXT.otpMismatch)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.fieldSummary);
    expect(otpInput()).toHaveValue('');
    expect(otpInput()).toHaveFocus();
  });

  it.each([
    ['OTP 무효', problem(400, 'MEMBER_WITHDRAWAL_OTP_INVALID'), WITHDRAWAL_TEXT.otpInvalid],
    ['503 세션 저장소', problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), WITHDRAWAL_TEXT.unavailable],
    ['잠금 충돌', problem(409, 'MEMBER_ADMIN_CHANGE_CONFLICT'), WITHDRAWAL_TEXT.conflict],
    ['결과 불명(500)', problem(500, 'COMMON_INTERNAL_ERROR'), WITHDRAWAL_TEXT.unknown],
  ])('%s면 발급 상태를 버리고 다시 받도록 안내한다', async (_name, failure, text) => {
    meSequence(() => HttpResponse.json(google()));
    onPost(WITHDRAWAL_OTP, issued);
    onPost(WITHDRAWAL, failure);
    const { user } = renderApp('/app/me/withdrawal');
    await issueAndFill(user);
    await user.click(submitButton());
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(text);
    expect(alert).toHaveTextContent(WITHDRAWAL_TEXT.reissueNeeded);
    expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
    // 발급 상태를 버려도 남은 재발급 대기(60초 간격)는 유지한다(FE-D086 (2))
    expect(screen.getByRole('button', { name: /초 뒤 다시 받기/ })).toBeDisabled();
  });

  it('마지막 ADMIN은 재발급 안내보다 실제 사유를 먼저 안내한다(FE-D083 (3))', async () => {
    meSequence(() => HttpResponse.json(google()));
    onPost(WITHDRAWAL_OTP, issued);
    onPost(WITHDRAWAL, problem(409, 'MEMBER_LAST_ADMIN_PROTECTED'));
    const { user } = renderApp('/app/me/withdrawal');
    await issueAndFill(user);
    await user.click(submitButton());
    const alert = await screen.findByRole('alert');
    expect(alert.textContent?.startsWith(WITHDRAWAL_TEXT.lastAdmin)).toBe(true);
    expect(alert).not.toHaveTextContent(WITHDRAWAL_TEXT.reissueNeeded);
    expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
  });

  it('403 CSRF면 발급 상태와 입력을 유지하고 다시 시도 안내', async () => {
    meSequence(() => HttpResponse.json(google()));
    onPost(WITHDRAWAL_OTP, issued);
    const bodies = onPost(WITHDRAWAL, problem(403, 'AUTH_CSRF_INVALID'), noContent);
    const { router, user } = renderApp('/app/me/withdrawal');
    await issueAndFill(user, '0420');
    await user.click(submitButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.retry);
    expect(otpInput()).toHaveValue('0420');
    await user.click(submitButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(bodies).toHaveLength(2);
  });

  it('409 예상 memberId 불일치면 OTP·입력 상태를 지우고 재인증 필요(FE-D082 (3))', async () => {
    meSequence(() => HttpResponse.json(google()));
    onPost(WITHDRAWAL_OTP, issued);
    onPost(WITHDRAWAL, problem(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH'));
    const { router, fake, user } = renderApp('/app/me/withdrawal');
    await issueAndFill(user, '0420');
    await user.click(submitButton());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('로그인 상태를 확인할 수 없어 다시 로그인이 필요합니다.')).toBeInTheDocument();
    expect(screen.queryByDisplayValue('0420')).toBeNull();
    expect(fake.posted).toEqual([]);
  });

  it('발급 결과 불명은 탈퇴 결과 불명과 다른 문구이고 발급 상태를 만들지 않는다(④ 보완 1)', async () => {
    meSequence(() => HttpResponse.json(google()));
    const issues = onPost(WITHDRAWAL_OTP, () => HttpResponse.error());
    const { user } = renderApp('/app/me/withdrawal');
    await user.click(await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    await user.click(issueButton());
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(WITHDRAWAL_TEXT.issueUnknown);
    expect(alert).not.toHaveTextContent(WITHDRAWAL_TEXT.unknown);
    expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
    expect(issues).toHaveLength(1);
  });

  it('429 발급 제한은 Retry-After를 안내한다', async () => {
    meSequence(() => HttpResponse.json(google()));
    onPost(WITHDRAWAL_OTP, problem(429, 'AUTH_OTP_RATE_LIMITED', { 'Retry-After': '45' }));
    const { user } = renderApp('/app/me/withdrawal');
    await user.click(await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    await user.click(issueButton());
    expect(await screen.findByText(WITHDRAWAL_TEXT.tooManyWithTime(1))).toBeInTheDocument();
  });
});

describe('S6 보완(FE-D086)', () => {
  it('재발급 결과를 모르면 기존 발급 상태도 버리고 발급 결과 불명을 안내한다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      meSequence(() => HttpResponse.json(google()));
      const issues = onPost(WITHDRAWAL_OTP, issued, () => HttpResponse.error());
      const { user } = renderApp('/app/me/withdrawal', { advanceTimers: vi.advanceTimersByTime });
      await issueAndFill(user, '0420');
      await act(async () => {
        vi.advanceTimersByTime(61_000);
      });
      await user.click(screen.getByRole('button', { name: WITHDRAWAL_TEXT.reissueOtp }));
      const alert = await screen.findByRole('alert');
      expect(alert).toHaveTextContent(WITHDRAWAL_TEXT.issueUnknown);
      expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
      expect(submitButton()).toBeDisabled();
      expect(issues).toHaveLength(2);
    } finally {
      vi.useRealTimers();
    }
  });

  it('탈퇴 요청 뒤 화면을 떠나도 요청은 계속되고, 같은 세대의 204면 탈퇴 전환·다른 탭 알림을 한다', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    meSequence(() => HttpResponse.json(local()));
    const bodies = onPost(WITHDRAWAL, async () => {
      await gate;
      return noContent();
    });
    const { router, fake, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    await waitFor(() => expect(bodies).toHaveLength(1));
    await act(async () => {
      await router.navigate('/app/me');
    });
    expect(screen.queryByRole('checkbox', { name: WITHDRAWAL_TEXT.agree })).toBeNull();
    release();
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(router.state.location.search).toBe('');
    expect(await screen.findByText(WITHDRAWAL_TEXT.done)).toBeInTheDocument();
    expect(fake.posted).toMatchObject([{ type: 'logout' }]);
  });

  it('화면을 떠난 뒤 세대가 바뀌었으면 늦게 온 204로 탈퇴 전환을 하지 않는다', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    meSequence(() => HttpResponse.json(local()));
    onPost(WITHDRAWAL, async () => {
      await gate;
      return noContent();
    });
    const { router, fake, user } = renderApp('/app/me/withdrawal');
    await fillLocal(user);
    await user.click(submitButton());
    await act(async () => {
      await router.navigate('/app/me');
    });
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'logout', id: crypto.randomUUID(), sender: 'other-tab' }));
    release();
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('로그아웃했습니다.')).toBeInTheDocument();
    expect(screen.queryByText(WITHDRAWAL_TEXT.done)).toBeNull();
    expect(fake.posted).toEqual([]);
  });
});

describe('CodeRabbit 반영(FE-D087)', () => {
  it('재발급 메일 발송 실패(503 MEMBER_OTP_DELIVERY_UNAVAILABLE)면 기존 발급 상태(입력·만료 표시)를 버리고 안내한다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      meSequence(() => HttpResponse.json(google()));
      const issues = onPost(WITHDRAWAL_OTP, issued, problem(503, 'MEMBER_OTP_DELIVERY_UNAVAILABLE'));
      const { user } = renderApp('/app/me/withdrawal', { advanceTimers: vi.advanceTimersByTime });
      await issueAndFill(user, '0420');
      await act(async () => {
        vi.advanceTimersByTime(61_000);
      });
      await user.click(screen.getByRole('button', { name: WITHDRAWAL_TEXT.reissueOtp }));
      expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.deliveryUnavailable);
      expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
      expect(screen.queryByText(/남은 시간/)).toBeNull();
      expect(submitButton()).toBeDisabled();
      expect(issues).toHaveLength(2);
    } finally {
      vi.useRealTimers();
    }
  });

  // CodeRabbit 2차 AR-1(FE-D088): 서버는 이전 OTP를 교체한 뒤 발송 확인 기록 단계에서도 저장소 503을 낼 수 있다
  it('재발급이 503 AUTH_SESSION_STORE_UNAVAILABLE이면 기존 발급 상태를 버리고 재발급 대기는 유지한다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      meSequence(() => HttpResponse.json(google()));
      const issues = onPost(WITHDRAWAL_OTP, issued, problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE'));
      const { user } = renderApp('/app/me/withdrawal', { advanceTimers: vi.advanceTimersByTime });
      await issueAndFill(user, '0420');
      await act(async () => {
        vi.advanceTimersByTime(61_000);
      });
      await user.click(screen.getByRole('button', { name: WITHDRAWAL_TEXT.reissueOtp }));
      expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.unavailable);
      expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
      expect(screen.queryByText(/남은 시간/)).toBeNull();
      expect(submitButton()).toBeDisabled();
      expect(issues).toHaveLength(2);
    } finally {
      vi.useRealTimers();
    }
  });

  it('전송 전에 끝난 재발급 실패는 기존 발급 상태를 유지한다(전송 전 실패 정책 유지)', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      meSequence(() => HttpResponse.json(google()));
      const issues = onPost(WITHDRAWAL_OTP, issued);
      const { user } = renderApp('/app/me/withdrawal', { advanceTimers: vi.advanceTimersByTime });
      await issueAndFill(user, '0420');
      await act(async () => {
        vi.advanceTimersByTime(61_000);
      });
      // CSRF 토큰 확보가 503으로 끝나 발급 요청은 서버에 가지 않는다(beforeSend)
      document.cookie = 'XSRF-TOKEN=; path=/; max-age=0';
      server.use(http.get('*/api/v1/auth/csrf', problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')));
      await user.click(screen.getByRole('button', { name: WITHDRAWAL_TEXT.reissueOtp }));
      expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.issueRetry);
      expect(otpInput()).toHaveValue('0420');
      expect(issues).toHaveLength(1);
    } finally {
      vi.useRealTimers();
    }
  });

  it('첫 발급의 메일 발송 실패는 발급 상태를 만들지 않고, 그 밖의 발급 실패 안내는 그대로다', async () => {
    meSequence(() => HttpResponse.json(google()));
    onPost(WITHDRAWAL_OTP, problem(503, 'MEMBER_OTP_DELIVERY_UNAVAILABLE'));
    const { user } = renderApp('/app/me/withdrawal');
    await user.click(await screen.findByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    await user.click(issueButton());
    expect(await screen.findByRole('alert')).toHaveTextContent(WITHDRAWAL_TEXT.deliveryUnavailable);
    expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
    expect(issueButton()).toBeEnabled();
  });
});
