import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AUTH_CHANNEL_NAME } from '../../features/auth/authChannel';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { PASSWORD_TEXT } from '../../features/password/passwordText';
import { MESSAGES } from '../../features/signup/signupValidation';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T062(진입점·GOOGLE·프로필 상태)·FE-T066(변경 화면)·FE-T068(회원 단위 429)·FE-T070(비밀 값 비노출).
// 실제 인증 어댑터·앱 레이아웃·공유 회원 프로필로 띄운다(인증 세대 1, 회원 7). FE-D063 (3)·(4), FE-D066, FE-D067, FE-D069.

const ME = '*/api/v1/members/me';
const CHANGE = '*/api/v1/members/me/password';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const CURRENT = '현재 비밀번호 1234';
const NEXT = '바꿀 새 비밀번호 99';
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

function onChange(responder: () => Response | Promise<Response>) {
  const bodies: { currentPassword: string; newPassword: string }[] = [];
  server.use(
    http.put(CHANGE, async ({ request }) => {
      bodies.push((await request.json()) as { currentPassword: string; newPassword: string });
      return responder();
    }),
  );
  return bodies;
}

const problem = (status: number, body: Record<string, unknown>, headers: Record<string, string> = PROBLEM) => () =>
  HttpResponse.json({ status, ...body }, { status, headers });

function renderApp(path: string, options: { advanceTimers?: (ms: number) => void } = {}) {
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(<AppProviders router={router} adapter={adapter} client={apiClient} />);
  const user = userEvent.setup(options.advanceTimers === undefined ? {} : { advanceTimers: options.advanceTimers });
  return { router, fake, user };
}

const current = () => screen.getByLabelText(PASSWORD_TEXT.currentPassword);
const next = () => screen.getByLabelText(PASSWORD_TEXT.newPassword);
const confirm = () => screen.getByLabelText(PASSWORD_TEXT.newPasswordConfirm);
const submit = () => screen.getByRole('button', { name: /비밀번호 변경|처리 중|잠시 후/ });

async function fill(user: ReturnType<typeof userEvent.setup>, values = { current: CURRENT, next: NEXT, confirm: NEXT }) {
  await user.clear(current());
  if (values.current !== '') await user.type(current(), values.current);
  await user.clear(next());
  if (values.next !== '') await user.type(next(), values.next);
  await user.clear(confirm());
  if (values.confirm !== '') await user.type(confirm(), values.confirm);
}

// apiClient는 앱 전체가 쓰는 하나뿐인 Client라 CSRF 무효 표시가 테스트 사이에 남는다. 테스트마다 새 토큰을 쓰고 재발급을 응답한다.
let csrfSeq = 0;
beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  csrfSeq += 1;
  document.cookie = `XSRF-TOKEN=c${csrfSeq}; path=/`;
  server.use(
    http.post('*/api/v1/auth/refresh', problem(401, { code: 'AUTH_REFRESH_INVALID' })),
    http.get('*/api/v1/auth/csrf', () => {
      csrfSeq += 1;
      document.cookie = `XSRF-TOKEN=c${csrfSeq}; path=/`;
      return new HttpResponse(null, { status: 204 });
    }),
  );
});

describe('진입점과 프로필 상태(FE-T062)', () => {
  it('내 정보 화면은 LOCAL에게만 비밀번호 변경 링크를 보인다', async () => {
    meSequence(() => HttpResponse.json(local()));
    renderApp('/app/me');
    const main = await screen.findByRole('main');
    expect(await within(main).findByRole('link', { name: PASSWORD_TEXT.changeLink })).toHaveAttribute('href', '/app/me/password');
  });

  it('GOOGLE은 내 정보 화면에 링크가 없다', async () => {
    meSequence(() => HttpResponse.json(google()));
    renderApp('/app/me');
    const main = await screen.findByRole('main');
    await within(main).findByText('Google 계정');
    expect(within(main).queryByRole('link', { name: PASSWORD_TEXT.changeLink })).toBeNull();
  });

  it('GOOGLE이 변경 화면에 직접 오면 폼 없이 안내와 내 정보 링크를 보인다', async () => {
    const bodies = onChange(() => new HttpResponse(null, { status: 204 }));
    meSequence(() => HttpResponse.json(google()));
    renderApp('/app/me/password');
    expect(await screen.findByText(PASSWORD_TEXT.googleAccount)).toBeInTheDocument();
    expect(screen.queryByLabelText(PASSWORD_TEXT.currentPassword)).toBeNull();
    expect(screen.getByRole('link', { name: PASSWORD_TEXT.backToMyInfo })).toHaveAttribute('href', '/app/me');
    expect(bodies).toHaveLength(0);
  });

  it('미인증이면 로그인 화면으로 간다', async () => {
    meSequence(problem(401, { code: 'AUTH_UNAUTHENTICATED' }));
    const { router } = renderApp('/app/me/password');
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(new URLSearchParams(router.state.location.search).get('from')).toBe('/app/me/password');
  });

  it('프로필을 불러오는 동안 로딩, 실패하면 안내와 다시 시도(자동 재조회 없음), 성공하면 폼', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const calls = meSequence(
      () => HttpResponse.json(local()),
      async () => {
        await gate;
        return problem(503, { code: 'AUTH_SESSION_STORE_UNAVAILABLE' })();
      },
      () => HttpResponse.json(local()),
    );
    const { user } = renderApp('/app/me/password');
    const main = await screen.findByRole('main');
    expect(await within(main).findByText(PASSWORD_TEXT.profileLoading)).toBeInTheDocument();
    release();
    expect(await within(main).findByText(PASSWORD_TEXT.profileLoadFailed)).toBeInTheDocument();
    expect(calls.count).toBe(2);
    await user.click(within(main).getByRole('button', { name: PASSWORD_TEXT.retry }));
    expect(await screen.findByLabelText(PASSWORD_TEXT.currentPassword)).toBeInTheDocument();
    expect(calls.count).toBe(3);
  });
});

describe('변경 요청과 결과(FE-T066)', () => {
  it('클라이언트 검증: 현재 비밀번호 필수·길이, 새 비밀번호 아이디 파생어, 확인 불일치는 요청 없이 알린다', async () => {
    meSequence(() => HttpResponse.json(local()));
    const bodies = onChange(() => new HttpResponse(null, { status: 204 }));
    const { user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await user.click(submit());
    expect(screen.getByText(PASSWORD_TEXT.currentRequired)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(PASSWORD_TEXT.fieldSummary); // 제출 실패 오류 요약(FE-D028)
    expect(current()).toHaveFocus();
    await fill(user, { current: 'short', next: 'tester01!!!!', confirm: 'x' });
    await user.click(submit());
    expect(screen.getByText(PASSWORD_TEXT.currentLength)).toBeInTheDocument();
    expect(screen.getByText(MESSAGES.passwordContextWord)).toBeInTheDocument();
    expect(screen.getByText(MESSAGES.passwordMismatch)).toBeInTheDocument();
    expect(bodies).toHaveLength(0);
  });

  it('204면 /app/me로 replace 이동해 변경 안내를 한 번 보이고 인증을 유지한다', async () => {
    meSequence(() => HttpResponse.json(local()));
    const bodies = onChange(() => new HttpResponse(null, { status: 204 }));
    const { router, user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/me'));
    expect(router.state.historyAction).toBe('REPLACE');
    expect(await screen.findByText(PASSWORD_TEXT.changeDone)).toBeInTheDocument();
    expect(bodies).toEqual([{ currentPassword: CURRENT, newPassword: NEXT }]);
    expect(screen.getByRole('banner')).toBeInTheDocument();
    await waitFor(() => expect(router.state.location.state).toBeNull());
  });

  it('현재 비밀번호 불일치는 현재 칸만 비우고 포커스, 새 비밀번호는 유지', async () => {
    meSequence(() => HttpResponse.json(local()));
    onChange(problem(400, { code: 'MEMBER_CURRENT_PASSWORD_MISMATCH' }));
    const { user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    expect(await screen.findByText(PASSWORD_TEXT.currentMismatch)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(PASSWORD_TEXT.fieldSummary);
    expect(current()).toHaveValue('');
    expect(current()).toHaveFocus();
    expect(next()).toHaveValue(NEXT);
    expect(confirm()).toHaveValue(NEXT);
  });

  it.each<[string, () => Response | Promise<Response>, string]>([
    ['새 비밀번호 필드 오류', problem(400, { code: 'COMMON_INVALID_INPUT', errors: [{ field: 'newPassword', message: '서버 필드 오류' }] }), '서버 필드 오류'],
    ['유출 비밀번호', problem(400, { code: 'MEMBER_PASSWORD_BREACHED' }), PASSWORD_TEXT.breached],
    ['409', problem(409, { code: 'MEMBER_PASSWORD_CHANGE_CONFLICT' }), PASSWORD_TEXT.conflict],
    ['CSRF 403', problem(403, { code: 'AUTH_CSRF_INVALID' }), PASSWORD_TEXT.csrfRetry],
    ['503 세션 저장소', problem(503, { code: 'AUTH_SESSION_STORE_UNAVAILABLE' }), PASSWORD_TEXT.retryLater],
    ['503 유출 검사', problem(503, { code: 'MEMBER_PASSWORD_CHECK_UNAVAILABLE' }), PASSWORD_TEXT.retryLater],
  ])('%s: 안내하고 입력을 모두 유지하며 다시 보내지 않는다', async (_name, responder, text) => {
    meSequence(() => HttpResponse.json(local()));
    const bodies = onChange(responder);
    const { user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(current()).toHaveValue(CURRENT);
    expect(next()).toHaveValue(NEXT);
    expect(bodies).toHaveLength(1);
  });

  it('서버가 GOOGLE이라 거절하면(NOT_ALLOWED) 폼을 숨기고 안내', async () => {
    meSequence(() => HttpResponse.json(local()));
    onChange(problem(400, { code: 'MEMBER_PASSWORD_CHANGE_NOT_ALLOWED' }));
    const { user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    expect(await screen.findByText(PASSWORD_TEXT.googleAccount)).toBeInTheDocument();
    expect(screen.queryByLabelText(PASSWORD_TEXT.currentPassword)).toBeNull();
  });

  it.each<[string, () => Response | Promise<Response>]>([
    ['500', problem(500, { code: 'COMMON_INTERNAL_ERROR' })],
    ['명시되지 않은 503', problem(503, { code: 'COMMON_RATE_LIMIT_UNAVAILABLE' })],
    ['예상 밖 2xx(200)', () => new HttpResponse(null, { status: 200 })],
    ['전송 뒤 network', () => HttpResponse.error()],
  ])('%s: 결과 불명이라 세 칸을 모두 비우고 폼은 남기며 안내, 인증 유지·다시 보내지 않음', async (_name, responder) => {
    meSequence(() => HttpResponse.json(local()));
    const bodies = onChange(responder);
    const { router, user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    expect(await screen.findByText(PASSWORD_TEXT.changeUnknown)).toHaveAttribute('role', 'alert');
    expect(current()).toHaveValue('');
    expect(next()).toHaveValue('');
    expect(confirm()).toHaveValue('');
    expect(router.state.location.pathname).toBe('/app/me/password');
    expect(bodies).toHaveLength(1);
  });

  it('403 DISABLED면 세션을 끝내고 로그인 화면에서 계정 사용 중지를 안내한다', async () => {
    meSequence(() => HttpResponse.json(local()));
    onChange(problem(403, { code: 'MEMBER_ACCOUNT_DISABLED' }));
    const { router, user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(await screen.findByText('사용할 수 없는 계정입니다.')).toBeInTheDocument();
  });

  it('처리 중에는 세 칸이 읽기 전용이고 클릭·Enter를 여러 번 해도 1건', async () => {
    meSequence(() => HttpResponse.json(local()));
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const bodies = onChange(async () => {
      await gate;
      return problem(409, { code: 'MEMBER_PASSWORD_CHANGE_CONFLICT' })();
    });
    const { user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    await waitFor(() => expect(bodies).toHaveLength(1));
    for (const field of [current(), next(), confirm()]) expect(field).toHaveAttribute('readonly');
    await user.click(submit());
    await user.type(confirm(), '{Enter}');
    release();
    expect(await screen.findByText(PASSWORD_TEXT.conflict)).toBeInTheDocument();
    expect(bodies).toHaveLength(1);
  });

  it('요청 중 인증 세대가 바뀌면(다른 탭 로그아웃) 늦은 성공 응답으로 이동하지 않고 입력을 버린다', async () => {
    const calls = meSequence(() => HttpResponse.json(local()));
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    onChange(async () => {
      await gate;
      return new HttpResponse(null, { status: 204 });
    });
    const { router, fake, user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'logout', id: crypto.randomUUID(), sender: 'other-tab' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    release();
    await act(() => new Promise((resolve) => setTimeout(resolve, 30)));
    expect(router.state.location.pathname).toBe('/login');
    expect(screen.queryByText(PASSWORD_TEXT.changeDone)).toBeNull();
    expect(screen.queryByDisplayValue(CURRENT)).toBeNull();
    expect(calls.count).toBeGreaterThanOrEqual(1);
  });
});

describe('회원 단위 429(FE-T068)', () => {
  it('Retry-After 동안 버튼·Enter를 막고 회원 단위 문구로 안내, 입력 유지', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      meSequence(() => HttpResponse.json(local()));
      const bodies = onChange(problem(429, { code: 'MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED' }, { ...PROBLEM, 'Retry-After': '900' }));
      const { user } = renderApp('/app/me/password', { advanceTimers: vi.advanceTimersByTime });
      await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
      await fill(user);
      await user.click(submit());
      expect(await screen.findByText(PASSWORD_TEXT.changeBlockedWithTime(15))).toBeInTheDocument();
      expect(submit()).toBeDisabled();
      await user.type(confirm(), '{Enter}');
      expect(bodies).toHaveLength(1);
      expect(current()).toHaveValue(CURRENT);
      await act(async () => {
        vi.advanceTimersByTime(900_000);
      });
      expect(submit()).toBeEnabled();
      expect(bodies).toHaveLength(1);
    } finally {
      vi.useRealTimers();
    }
  });

  it('Retry-After 없는 회원 단위 429는 시간 없이 안내하고 막지 않는다', async () => {
    meSequence(() => HttpResponse.json(local()));
    onChange(problem(429, { code: 'MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED' }));
    const { user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    expect(await screen.findByText(PASSWORD_TEXT.changeBlocked)).toBeInTheDocument();
    expect(submit()).toBeEnabled();
  });
});

describe('비밀 값 비노출(FE-T070)', () => {
  it('비밀번호가 console·저장소·history.state에 남지 않는다', async () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) => vi.spyOn(console, m));
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    meSequence(() => HttpResponse.json(local()));
    onChange(problem(500, { code: 'COMMON_INTERNAL_ERROR' }));
    const { router, user } = renderApp('/app/me/password');
    await screen.findByLabelText(PASSWORD_TEXT.currentPassword);
    await fill(user);
    await user.click(submit());
    await screen.findByText(PASSWORD_TEXT.changeUnknown);
    const logged = spies.flatMap((spy) => spy.mock.calls.map((args) => args.map(String).join(' '))).join('\n');
    expect(logged).not.toContain(CURRENT);
    expect(logged).not.toContain(NEXT);
    expect(setItem.mock.calls.map((args) => args.join('=')).join('\n')).not.toContain(NEXT);
    expect(JSON.stringify(router.state.location.state ?? null)).not.toContain(NEXT);
  });
});
