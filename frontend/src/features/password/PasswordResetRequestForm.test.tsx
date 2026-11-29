import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { server } from '../../test/msw/server';
import { MESSAGES } from '../signup/signupValidation';
import { PasswordResetRequestForm } from './PasswordResetRequestForm';
import { PASSWORD_TEXT } from './passwordText';

// FE-T065(재설정 요청 화면)·FE-T068(429 대기). FE-D068 (2)·(3)·(4).

const RESET = '*/api/v1/auth/password-reset';
const PROBLEM = { 'Content-Type': 'application/problem+json' };

function respond(status: number, body: Record<string, unknown> | null = null, headers: Record<string, string> = PROBLEM) {
  const bodies: unknown[] = [];
  server.use(
    http.post(RESET, async ({ request }) => {
      bodies.push(await request.json());
      return body === null ? new HttpResponse(null, { status }) : HttpResponse.json(body, { status, headers });
    }),
  );
  return bodies;
}

function hold(status: number) {
  const bodies: unknown[] = [];
  let release = () => undefined as void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  server.use(
    http.post(RESET, async ({ request }) => {
      bodies.push(await request.json());
      await gate;
      return new HttpResponse(null, { status });
    }),
  );
  return { bodies, release: () => release() };
}

const email = () => screen.getByLabelText(PASSWORD_TEXT.email);
const submit = () => screen.getByRole('button', { name: /재설정 링크 받기|처리 중|잠시 후/ });

function renderForm(options: { advanceTimers?: (ms: number) => void } = {}) {
  const user = userEvent.setup(options.advanceTimers === undefined ? {} : { advanceTimers: options.advanceTimers });
  const view = render(<PasswordResetRequestForm client={createApiClient()} />);
  return { user, ...view };
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});
afterEach(() => {
  vi.useRealTimers();
});

describe('재설정 요청 입력과 202', () => {
  it('빈 값·형식 오류는 요청 없이 칸 옆에 알리고 그 칸으로 포커스한다', async () => {
    const bodies = respond(202);
    const { user } = renderForm();
    await user.click(submit());
    expect(screen.getByText(MESSAGES.emailRequired)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(PASSWORD_TEXT.fieldSummary); // 제출 실패 오류 요약(FE-D028)
    expect(email()).toHaveFocus();
    await user.type(email(), 'nope');
    await user.click(submit());
    expect(screen.getByText(MESSAGES.emailFormat)).toBeInTheDocument();
    expect(bodies).toHaveLength(0);
  });

  it('202면 계정 유무와 관계없는 안내와 최근 발급 링크 안내를 보이고 입력을 유지한다', async () => {
    const bodies = respond(202);
    const { user } = renderForm();
    await user.type(email(), 'User@Example.com');
    await user.click(submit());
    const status = await screen.findByRole('status');
    expect(status).toHaveTextContent(PASSWORD_TEXT.requestAccepted);
    expect(status).toHaveTextContent(PASSWORD_TEXT.latestLinkOnly);
    expect(email()).toHaveValue('User@Example.com');
    // 정규화(strip·소문자)는 Backend가 한다(MB-D034 ①). 화면은 Java strip만 거쳐 보낸다
    expect(bodies).toEqual([{ email: 'User@Example.com' }]);
  });
});

describe('실패 분류', () => {
  it('400 email 필드 오류는 칸 옆 서버 문구와 포커스', async () => {
    respond(400, { code: 'COMMON_INVALID_INPUT', errors: [{ field: 'email', message: '올바른 형식의 이메일 주소여야 합니다' }] });
    const { user } = renderForm();
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    expect(await screen.findByText('올바른 형식의 이메일 주소여야 합니다')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(PASSWORD_TEXT.fieldSummary);
    expect(email()).toHaveFocus();
  });

  it('오류를 고치면 요약을 끄고, 다시 실패하면 다시 알린다', async () => {
    respond(202);
    const { user } = renderForm();
    await user.click(submit());
    expect(screen.getByRole('alert')).toHaveTextContent(PASSWORD_TEXT.fieldSummary);
    await user.type(email(), 'a');
    expect(screen.queryByRole('alert')).toBeNull();
    await user.click(submit());
    expect(screen.getByRole('alert')).toHaveTextContent(PASSWORD_TEXT.fieldSummary);
  });

  it.each<[string, number, Record<string, unknown> | null, string]>([
    ['500', 500, { code: 'COMMON_INTERNAL_ERROR' }, PASSWORD_TEXT.requestUnknown],
    ['예상 밖 2xx(200)', 200, null, PASSWORD_TEXT.requestUnknown],
    ['명시되지 않은 503', 503, { code: 'OTHER' }, PASSWORD_TEXT.requestUnknown],
    ['503 RATE_LIMIT_UNAVAILABLE', 503, { code: 'COMMON_RATE_LIMIT_UNAVAILABLE' }, PASSWORD_TEXT.retryLater],
    ['CSRF 403', 403, { code: 'AUTH_CSRF_INVALID' }, PASSWORD_TEXT.csrfRetry],
  ])('%s: 안내하고 입력을 유지하며 다시 보내지 않는다', async (_name, status, body, text) => {
    const bodies = respond(status, body);
    const { user } = renderForm();
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(email()).toHaveValue('a@b.c');
    expect(bodies).toHaveLength(1);
  });

  it('전송 뒤 network 오류는 결과 불명이고, 다음 행동이 필요한 안내라 alert로 알린다', async () => {
    server.use(http.post(RESET, () => HttpResponse.error()));
    const { user } = renderForm();
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    expect(await screen.findByRole('alert')).toHaveTextContent(PASSWORD_TEXT.requestUnknown);
  });

  it('CSRF 토큰을 받지 못해 보내기 전에 끝나면(beforeSend) 요청되지 않음 안내', async () => {
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
    server.use(http.get('*/api/v1/auth/csrf', () => HttpResponse.error()));
    const bodies = respond(202);
    const { user } = renderForm();
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    expect(await screen.findByText(PASSWORD_TEXT.requestNotSent)).toBeInTheDocument();
    expect(bodies).toHaveLength(0);
  });
});

describe('제출 가드', () => {
  it('처리 중에는 입력을 읽기 전용으로 두고, 클릭·Enter를 여러 번 해도 요청은 1건', async () => {
    const held = hold(202);
    const { user } = renderForm();
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    await vi.waitFor(() => expect(held.bodies).toHaveLength(1));
    expect(email()).toHaveAttribute('readonly');
    await user.click(submit());
    await user.type(email(), '{Enter}');
    held.release();
    expect(await screen.findByRole('status')).toHaveTextContent(PASSWORD_TEXT.requestAccepted);
    expect(held.bodies).toHaveLength(1);
    expect(email()).not.toHaveAttribute('readonly');
  });

  it('화면을 떠나면 늦은 응답을 반영하지 않는다', async () => {
    const held = hold(202);
    const { user, unmount } = renderForm();
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    await vi.waitFor(() => expect(held.bodies).toHaveLength(1));
    const errors = vi.spyOn(console, 'error');
    unmount();
    held.release();
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(errors).not.toHaveBeenCalled();
  });
});

describe('429 대기(FE-T068)', () => {
  it('Retry-After 동안 버튼·Enter를 막고 약 N분 안내, 지나면 다시 켜지되 자동 제출하지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const bodies = respond(429, { code: 'COMMON_TOO_MANY_REQUESTS' }, { ...PROBLEM, 'Retry-After': '120' });
    const { user } = renderForm({ advanceTimers: vi.advanceTimersByTime });
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    expect(await screen.findByText(PASSWORD_TEXT.tooManyWithTime(2))).toBeInTheDocument();
    expect(submit()).toBeDisabled();
    await user.type(email(), '{Enter}');
    expect(bodies).toHaveLength(1);
    await act(async () => {
      vi.advanceTimersByTime(120_000);
    });
    expect(submit()).toBeEnabled();
    expect(bodies).toHaveLength(1);
  });

  it.each([['없음', undefined], ['잘못된 값', 'abc'], ['0', '0']])('Retry-After %s이면 시간 없이 안내하고 막지 않는다', async (_name, value) => {
    respond(429, { code: 'COMMON_TOO_MANY_REQUESTS' }, value === undefined ? PROBLEM : { ...PROBLEM, 'Retry-After': value });
    const { user } = renderForm();
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    expect(await screen.findByText(PASSWORD_TEXT.tooMany)).toBeInTheDocument();
    expect(submit()).toBeEnabled();
  });

  it('타이머 최대값(2^31-1ms)보다 긴 대기도 마감 전에 풀리지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const seconds = 30 * 24 * 3600;
    respond(429, { code: 'COMMON_TOO_MANY_REQUESTS' }, { ...PROBLEM, 'Retry-After': String(seconds) });
    const { user } = renderForm({ advanceTimers: vi.advanceTimersByTime });
    await user.type(email(), 'a@b.c');
    await user.click(submit());
    await screen.findByText(/분 뒤 다시 시도/);
    await act(async () => {
      vi.advanceTimersByTime(2 ** 31);
    });
    expect(submit()).toBeDisabled();
    await act(async () => {
      vi.advanceTimersByTime(seconds * 1000 - 2 ** 31);
    });
    expect(submit()).toBeEnabled();
  });
});
