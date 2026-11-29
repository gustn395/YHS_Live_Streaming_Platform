import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { StrictMode } from 'react';
import { createBrowserRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AuthAdapter } from '../../features/auth/authAdapter';
import { unavailableAuthAdapter } from '../../features/auth/unavailableAuthAdapter';
import { PASSWORD_TEXT } from '../../features/password/passwordText';
import { MESSAGES } from '../../features/signup/signupValidation';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T063(토큰 추출·주소 정리)·FE-T064(확정 화면)·FE-T070(비밀 값 비노출). FE-D063 (2)·FE-D064·FE-D065.
// 실제 BrowserRouter로 띄워 history.state 보존과 같은 경로의 새 토큰 진입을 확인한다.

const T1 = 'q3k5Y1mQ8e2Xr9WbVt0LcN4hJ6sAzUoPiK7gD1fE2rT';
const T2 = 'Z9y8X7w6V5u4T3s2R1q0P9o8N7m6L5k4J3i2H1g0F_-';
const CONFIRM = '*/api/v1/auth/password-reset/confirm';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const NEW_PASSWORD = '새로운 비밀번호 777';

type Responder = (body: { token: string; newPassword: string }) => Response | Promise<Response>;

function onConfirm(responder: Responder) {
  const bodies: { token: string; newPassword: string }[] = [];
  server.use(
    http.post(CONFIRM, async ({ request }) => {
      const body = (await request.json()) as { token: string; newPassword: string };
      bodies.push(body);
      return responder(body);
    }),
  );
  return bodies;
}

const status = (code: number) => () => new HttpResponse(null, { status: code });
const problem = (code: number, body: Record<string, unknown>) => () => HttpResponse.json(body, { status: code, headers: PROBLEM });

function renderAt(url: string, options: { strict?: boolean; adapter?: AuthAdapter<unknown>; state?: unknown } = {}) {
  window.history.replaceState(options.state ?? null, '', url);
  const router = createBrowserRouter(appRoutes);
  const app = <AppProviders router={router} adapter={options.adapter ?? unavailableAuthAdapter} client={apiClient} />;
  const view = render(options.strict === true ? <StrictMode>{app}</StrictMode> : app);
  return { router, user: userEvent.setup(), ...view };
}

const newPassword = () => screen.getByLabelText(PASSWORD_TEXT.newPassword);
const confirmPassword = () => screen.getByLabelText(PASSWORD_TEXT.newPasswordConfirm);
const submit = () => screen.getByRole('button', { name: /비밀번호 재설정|처리 중|잠시 후/ });

async function fillAndSubmit(user: ReturnType<typeof userEvent.setup>, value = NEW_PASSWORD) {
  await user.clear(newPassword());
  await user.type(newPassword(), value);
  await user.clear(confirmPassword());
  await user.type(confirmPassword(), value);
  await user.click(submit());
}

// apiClient는 앱 전체가 쓰는 하나뿐인 Client라 CSRF 무효 표시가 테스트 사이에 남는다. 테스트마다 새 토큰을 쓰고 재발급을 응답한다.
let csrfSeq = 0;
beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  csrfSeq += 1;
  document.cookie = `XSRF-TOKEN=t${csrfSeq}; path=/`;
  server.use(
    http.get('*/api/v1/auth/csrf', () => {
      csrfSeq += 1;
      document.cookie = `XSRF-TOKEN=t${csrfSeq}; path=/`;
      return new HttpResponse(null, { status: 204 });
    }),
  );
});
afterEach(() => {
  window.history.replaceState(null, '', '/');
});

describe('토큰 추출과 주소 정리(FE-T063)', () => {
  it('fragment 토큰을 읽고 주소에서 지우며 기존 history.state를 그대로 둔다', async () => {
    const state = { usr: { from: 'mail' }, key: 'k1', idx: 0 };
    renderAt(`/password-reset#token=${T1}`, { state });
    expect(await screen.findByRole('heading', { name: PASSWORD_TEXT.confirmTitle })).toBeInTheDocument();
    expect(newPassword()).toBeInTheDocument();
    await waitFor(() => expect(window.location.hash).toBe(''));
    expect(window.location.pathname).toBe('/password-reset');
    expect(window.history.state).toEqual(state);
  });

  it('StrictMode의 초기화 재실행에도 읽은 토큰을 잃지 않는다', async () => {
    const bodies = onConfirm(status(204));
    const { user } = renderAt(`/password-reset#token=${T1}`, { strict: true });
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await waitFor(() => expect(window.location.hash).toBe(''));
    await fillAndSubmit(user);
    await waitFor(() => expect(bodies).toEqual([{ token: T1, newPassword: NEW_PASSWORD }]));
  });

  it('토큰이 없으면(새로고침 포함) 메일 링크를 다시 열라고 안내하고 폼·요청이 없다', async () => {
    const bodies = onConfirm(status(204));
    renderAt('/password-reset');
    expect(await screen.findByText(PASSWORD_TEXT.tokenMissing)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: PASSWORD_TEXT.toRequest })).toHaveAttribute('href', '/password-reset/request');
    expect(screen.queryByLabelText(PASSWORD_TEXT.newPassword)).not.toBeInTheDocument();
    expect(bodies).toHaveLength(0);
  });

  it.each([['42자', `#token=${T1.slice(1)}`], ['중복 토큰', `#token=${T1}&token=${T2}`]])('%s이면 주소에서 지우고 형식 오류 안내, 서버에 보내지 않는다', async (_name, hash) => {
    const bodies = onConfirm(status(204));
    renderAt(`/password-reset${hash}`);
    expect(await screen.findByText(PASSWORD_TEXT.tokenMalformed)).toBeInTheDocument();
    await waitFor(() => expect(window.location.hash).toBe(''));
    expect(screen.queryByLabelText(PASSWORD_TEXT.newPassword)).not.toBeInTheDocument();
    expect(bodies).toHaveLength(0);
  });

  it('같은 경로에서 새 토큰으로 들어오면 이전 입력을 버리고 새 토큰을 쓰며, 이전 토큰의 늦은 응답은 반영하지 않는다', async () => {
    let releaseFirst = () => undefined as void;
    const firstGate = new Promise<void>((resolve) => {
      releaseFirst = resolve;
    });
    const bodies = onConfirm(async (body) => {
      if (body.token === T1) {
        await firstGate;
        return new HttpResponse(null, { status: 204 });
      }
      return HttpResponse.json({ code: 'MEMBER_PASSWORD_BREACHED' }, { status: 400, headers: PROBLEM });
    });
    const { user, router } = renderAt(`/password-reset#token=${T1}`);
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await fillAndSubmit(user);
    await waitFor(() => expect(bodies).toHaveLength(1));

    act(() => {
      window.location.hash = `#token=${T2}`;
    });
    await waitFor(() => expect(window.location.hash).toBe(''));
    await waitFor(() => expect(newPassword()).toHaveValue(''));
    expect(confirmPassword()).toHaveValue('');

    releaseFirst();
    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(router.state.location.pathname).toBe('/password-reset');
    expect(screen.queryByText(PASSWORD_TEXT.resetDone)).not.toBeInTheDocument();

    await fillAndSubmit(user);
    expect(await screen.findByText(PASSWORD_TEXT.breached)).toBeInTheDocument();
    expect(bodies.map((b) => b.token)).toEqual([T1, T2]);
  });
});

describe('확정 요청과 결과(FE-T064)', () => {
  it('새 비밀번호 검증(아이디 없이)과 확인 불일치는 요청 없이 칸 옆에 알린다', async () => {
    const bodies = onConfirm(status(204));
    const { user } = renderAt(`/password-reset#token=${T1}`);
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await user.click(submit());
    expect(screen.getByText(MESSAGES.passwordRequired)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(PASSWORD_TEXT.fieldSummary); // 제출 실패 오류 요약(FE-D028)
    expect(newPassword()).toHaveFocus();
    await user.type(newPassword(), NEW_PASSWORD);
    await user.type(confirmPassword(), `${NEW_PASSWORD}x`);
    await user.click(submit());
    expect(screen.getByText(MESSAGES.passwordMismatch)).toBeInTheDocument();
    expect(bodies).toHaveLength(0);
  });

  it('204면 /login으로 replace 이동해 재설정 안내를 보이고, 로그인 상태는 바꾸지 않는다(로그아웃 요청 없음)', async () => {
    const authed: AuthAdapter<unknown> = { initialize: async () => ({ authenticated: true, principal: { memberId: 9, role: 'USER' } }) };
    let logoutCalls = 0;
    server.use(
      http.post('*/api/v1/auth/logout', () => {
        logoutCalls += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    onConfirm(status(204));
    const { user, router } = renderAt(`/password-reset#token=${T1}`, { adapter: authed });
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await fillAndSubmit(user);
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(router.state.historyAction).toBe('REPLACE');
    expect(await screen.findByText(PASSWORD_TEXT.resetDone)).toBeInTheDocument();
    expect(logoutCalls).toBe(0);
    // 인증 상태는 그대로라 보호 화면에 들어갈 수 있다(서버 판정은 다음 요청에서)
    await act(async () => {
      await router.navigate('/app');
    });
    expect(router.state.location.pathname).toBe('/app');
  });

  it.each<[string, () => Response | Promise<Response>, string]>([
    ['새 비밀번호 필드 오류', problem(400, { code: 'COMMON_INVALID_INPUT', errors: [{ field: 'newPassword', message: '서버 필드 오류' }] }), '서버 필드 오류'],
    ['유출 비밀번호', problem(400, { code: 'MEMBER_PASSWORD_BREACHED' }), PASSWORD_TEXT.breached],
    ['CSRF 403', problem(403, { code: 'AUTH_CSRF_INVALID' }), PASSWORD_TEXT.csrfRetry],
    ['429', problem(429, { code: 'COMMON_TOO_MANY_REQUESTS' }), PASSWORD_TEXT.tooMany],
    ['503 세션 저장소', problem(503, { code: 'AUTH_SESSION_STORE_UNAVAILABLE' }), PASSWORD_TEXT.retryLater],
    ['503 제한 저장소', problem(503, { code: 'COMMON_RATE_LIMIT_UNAVAILABLE' }), PASSWORD_TEXT.retryLater],
    ['503 유출 검사', problem(503, { code: 'MEMBER_PASSWORD_CHECK_UNAVAILABLE' }), PASSWORD_TEXT.retryLater],
  ])('%s: 토큰과 입력을 유지해 같은 토큰으로 다시 보낼 수 있다(자동 재전송 없음)', async (_name, first, text) => {
    let call = 0;
    const bodies = onConfirm(() => {
      call += 1;
      return call === 1 ? first() : HttpResponse.json({ code: 'MEMBER_PASSWORD_BREACHED' }, { status: 400, headers: PROBLEM });
    });
    const { user } = renderAt(`/password-reset#token=${T1}`);
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await fillAndSubmit(user);
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(bodies).toHaveLength(1);
    expect(newPassword()).toHaveValue(NEW_PASSWORD);
    await user.click(submit());
    await waitFor(() => expect(bodies).toHaveLength(2));
    expect(bodies[1]?.token).toBe(T1);
  });

  it('토큰 무효면 폼을 숨기고 만료·사용 안내와 재요청 링크를 보인다', async () => {
    onConfirm(problem(400, { code: 'MEMBER_PASSWORD_RESET_TOKEN_INVALID' }));
    const { user } = renderAt(`/password-reset#token=${T1}`);
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await fillAndSubmit(user);
    expect(await screen.findByText(PASSWORD_TEXT.tokenInvalid)).toBeInTheDocument();
    expect(screen.queryByLabelText(PASSWORD_TEXT.newPassword)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: PASSWORD_TEXT.toRequest })).toBeInTheDocument();
  });

  it.each<[string, () => Response | Promise<Response>]>([
    ['500', problem(500, { code: 'COMMON_INTERNAL_ERROR' })],
    ['명시되지 않은 503', problem(503, { code: 'OTHER' })],
    ['예상 밖 2xx(200)', status(200)],
    ['전송 뒤 network', () => HttpResponse.error()],
  ])('%s: 결과 불명이라 토큰·입력을 버리고 폼을 숨기며 로그인·재요청 링크를 보인다', async (_name, responder) => {
    const bodies = onConfirm(responder);
    const { user } = renderAt(`/password-reset#token=${T1}`);
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await fillAndSubmit(user);
    expect(await screen.findByText(PASSWORD_TEXT.confirmUnknown)).toBeInTheDocument();
    expect(screen.queryByLabelText(PASSWORD_TEXT.newPassword)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: PASSWORD_TEXT.toLogin })).toHaveAttribute('href', '/login');
    expect(screen.getByRole('link', { name: PASSWORD_TEXT.toRequest })).toBeInTheDocument();
    expect(bodies).toHaveLength(1);
  });

  it('처리 중에는 입력이 읽기 전용이고 클릭·Enter를 여러 번 해도 1건', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const bodies = onConfirm(async () => {
      await gate;
      return HttpResponse.json({ code: 'MEMBER_PASSWORD_BREACHED' }, { status: 400, headers: PROBLEM });
    });
    const { user } = renderAt(`/password-reset#token=${T1}`);
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await fillAndSubmit(user);
    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(newPassword()).toHaveAttribute('readonly');
    expect(confirmPassword()).toHaveAttribute('readonly');
    await user.click(submit());
    await user.type(confirmPassword(), '{Enter}');
    release();
    expect(await screen.findByText(PASSWORD_TEXT.breached)).toBeInTheDocument();
    expect(bodies).toHaveLength(1);
  });
});

describe('비밀 값 비노출(FE-T070)', () => {
  it('토큰·비밀번호가 console·저장소·history.state에 남지 않는다', async () => {
    const spies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) => vi.spyOn(console, m));
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    onConfirm(problem(500, { code: 'COMMON_INTERNAL_ERROR' }));
    const { user } = renderAt(`/password-reset#token=${T1}`);
    await screen.findByLabelText(PASSWORD_TEXT.newPassword);
    await fillAndSubmit(user);
    await screen.findByText(PASSWORD_TEXT.confirmUnknown);
    const logged = spies.flatMap((spy) => spy.mock.calls.map((args) => args.map(String).join(' '))).join('\n');
    expect(logged).not.toContain(T1);
    expect(logged).not.toContain(NEW_PASSWORD);
    const stored = setItem.mock.calls.map((args) => args.join('=')).join('\n');
    expect(stored).not.toContain(T1);
    expect(JSON.stringify(window.history.state)).not.toContain(T1);
    expect(window.location.href).not.toContain(T1);
  });
});
