import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { ApiRequestError } from '../../shared/api/requestOptions';
import { server } from '../../test/msw/server';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { changePassword, confirmPasswordReset, requestPasswordReset } from './passwordApi';

// FE-T069: 세 API의 본문·CSRF 헤더·인증 범위·잠금·엄격한 성공 상태(FE-D069, member module.md API 표 217~219행).

const TOKEN = 'q3k5Y1mQ8e2Xr9WbVt0LcN4hJ6sAzUoPiK7gD1fE2rT';
const RESET = '*/api/v1/auth/password-reset';
const CONFIRM = '*/api/v1/auth/password-reset/confirm';
const CHANGE = '*/api/v1/members/me/password';

interface Seen {
  body: unknown;
  csrf: string | null;
}

function capture(seen: Seen[], status: number) {
  return async ({ request }: { request: Request }) => {
    seen.push({ body: await request.json(), csrf: request.headers.get('X-XSRF-TOKEN') });
    return new HttpResponse(null, { status });
  };
}

async function failureOf(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error;
    throw error;
  }
  throw new Error('실패해야 한다');
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});

describe('requestPasswordReset', () => {
  it('공개(none) POST로 이메일만 보내고 CSRF 헤더를 붙인다. 202만 성공', async () => {
    const seen: Seen[] = [];
    server.use(http.post(RESET, capture(seen, 202)));
    await expect(requestPasswordReset(createApiClient(), { email: 'a@b.c' })).resolves.toBeUndefined();
    expect(seen).toEqual([{ body: { email: 'a@b.c' }, csrf: 't1' }]);
  });

  it.each([200, 201, 204])('%d은 예상 밖 2xx라 형식 오류(invalid-response)', async (status) => {
    server.use(http.post(RESET, () => new HttpResponse(null, { status })));
    const error = await failureOf(requestPasswordReset(createApiClient(), { email: 'a@b.c' }));
    expect(error.failure).toEqual({ kind: 'invalid-response', status });
  });

  it('인증 브리지가 없어도 보낸다(session 범위가 아님)', async () => {
    const seen: Seen[] = [];
    server.use(http.post(RESET, capture(seen, 202)));
    const client = createApiClient();
    await requestPasswordReset(client, { email: 'a@b.c' });
    expect(seen).toHaveLength(1);
  });
});

describe('confirmPasswordReset', () => {
  it('공개(none) POST로 token·newPassword를 원문 그대로 보낸다. 204만 성공', async () => {
    const seen: Seen[] = [];
    server.use(http.post(CONFIRM, capture(seen, 204)));
    await confirmPasswordReset(createApiClient(), { token: TOKEN, newPassword: ' 새 비밀번호 1234 ' });
    expect(seen).toEqual([{ body: { token: TOKEN, newPassword: ' 새 비밀번호 1234 ' }, csrf: 't1' }]);
  });

  it.each([200, 202])('%d은 예상 밖 2xx', async (status) => {
    server.use(http.post(CONFIRM, () => new HttpResponse(null, { status })));
    const error = await failureOf(confirmPasswordReset(createApiClient(), { token: TOKEN, newPassword: 'x' }));
    expect(error.failure).toEqual({ kind: 'invalid-response', status });
  });

  it('인증 브리지가 붙어 있어도 잠금을 쓰지 않는다', async () => {
    server.use(http.post(CONFIRM, () => new HttpResponse(null, { status: 204 })));
    const client = createApiClient();
    const fake = createFakeAuthBridge();
    client.attachAuthBridge(fake.bridge);
    await confirmPasswordReset(client, { token: TOKEN, newPassword: 'x' });
    expect(fake.stats.lockRuns).toBe(0);
  });
});

describe('changePassword', () => {
  it('session 범위 PUT을 인증 쿠키 잠금 안에서 보낸다. 본문은 원문 그대로, 204만 성공', async () => {
    const seen: Seen[] = [];
    server.use(http.put(CHANGE, capture(seen, 204)));
    const client = createApiClient();
    const fake = createFakeAuthBridge();
    client.attachAuthBridge(fake.bridge);
    await changePassword(client, { currentPassword: ' 현재 비밀번호 ', newPassword: '새 비밀번호 1234' });
    expect(seen).toEqual([{ body: { currentPassword: ' 현재 비밀번호 ', newPassword: '새 비밀번호 1234' }, csrf: 't1' }]);
    expect(fake.stats.lockRuns).toBe(1);
  });

  it('브리지가 없으면 보내지 않는다(session 범위, 무잠금 우회 없음)', async () => {
    let calls = 0;
    server.use(
      http.put(CHANGE, () => {
        calls += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    await expect(changePassword(createApiClient(), { currentPassword: 'a', newPassword: 'b' })).rejects.toBeInstanceOf(ApiRequestError);
    expect(calls).toBe(0);
  });

  it.each([200, 202])('%d은 예상 밖 2xx', async (status) => {
    server.use(http.put(CHANGE, () => new HttpResponse(null, { status })));
    const client = createApiClient();
    client.attachAuthBridge(createFakeAuthBridge().bridge);
    const error = await failureOf(changePassword(client, { currentPassword: 'a', newPassword: 'b' }));
    expect(error.failure).toEqual({ kind: 'invalid-response', status });
  });
});
