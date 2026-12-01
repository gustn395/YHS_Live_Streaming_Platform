import { http, HttpResponse, type JsonBodyType } from 'msw';
import { describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { createApiClient } from '../../shared/api/apiClient';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { fetchMe, logoutRequest, parseLoginSuccess, refreshSession, revokeAllSessions } from './memberAuthApi';

const ME = '*/api/v1/members/me';
const REFRESH = '*/api/v1/auth/refresh';
const LOGOUT = '*/api/v1/auth/logout';
const PROFILE = {
  memberId: 7,
  accountType: 'LOCAL',
  username: 'user_7',
  email: 'u7@example.com',
  emailVerified: true,
  nickname: 'n7',
  role: 'USER',
  accountStatus: 'ACTIVE',
};
const LOGIN_SUCCESS = { memberId: 7, role: 'USER', accessTokenExpiresAt: '2026-11-29T10:15:00Z' };

async function failureOf(promise: Promise<unknown>): Promise<ApiFailure> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ApiError) return error.failure;
    throw error;
  }
  throw new Error('요청이 성공했다');
}

// FE-T043·FE-T051: principal은 memberId·role뿐이다(FE-D050)
describe('fetchMe', () => {
  it('200 회원 정보에서 memberId·role만 principal로 돌려준다(개인정보는 버린다)', async () => {
    server.use(http.get(ME, () => HttpResponse.json(PROFILE)));
    await expect(fetchMe(createApiClient())).resolves.toEqual({ memberId: 7, role: 'USER' });
  });

  it.each<[string, JsonBodyType, number]>([
    ['memberId 0', { ...PROFILE, memberId: 0 }, 200],
    ['memberId 문자열', { ...PROFILE, memberId: '7' }, 200],
    ['role 빈 값', { ...PROFILE, role: '' }, 200],
    ['본문 없음', null, 200],
    ['200이 아닌 2xx', PROFILE, 202],
  ])('%s → invalid-response', async (_name, body, status) => {
    server.use(http.get(ME, () => HttpResponse.json(body, { status })));
    expect(await failureOf(fetchMe(createApiClient()))).toEqual({ kind: 'invalid-response', status });
  });

  it('401은 http 실패로 그대로 돌려준다(초기화 범위라 세션 상실을 알리지 않는다)', async () => {
    server.use(
      http.get(ME, () =>
        HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );
    const failure = await failureOf(fetchMe(createApiClient()));
    expect(failure).toMatchObject({ kind: 'http', status: 401, problem: { code: 'AUTH_UNAUTHENTICATED' } });
  });
});

describe('refreshSession', () => {
  it('CSRF 헤더와 함께 POST하고 로그인 성공 본문을 principal로 돌려준다', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    const tokens: (string | null)[] = [];
    server.use(
      http.post(REFRESH, ({ request }) => {
        tokens.push(request.headers.get('x-xsrf-token'));
        return HttpResponse.json(LOGIN_SUCCESS);
      }),
    );
    await expect(refreshSession(createApiClient())).resolves.toEqual({ memberId: 7, role: 'USER' });
    expect(tokens).toEqual(['t1']);
  });

  it('accessTokenExpiresAt이 Backend Instant 형식이 아니면 invalid-response(FE-D043)', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    server.use(http.post(REFRESH, () => HttpResponse.json({ ...LOGIN_SUCCESS, accessTokenExpiresAt: 'x' })));
    expect(await failureOf(refreshSession(createApiClient()))).toEqual({ kind: 'invalid-response', status: 200 });
  });
});

describe('logoutRequest', () => {
  it('204면 끝난다', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    server.use(http.post(LOGOUT, () => new HttpResponse(null, { status: 204 })));
    await expect(logoutRequest(createApiClient())).resolves.toBeUndefined();
  });

  it('204가 아닌 2xx는 invalid-response(성공으로 단정하지 않는다)', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    server.use(http.post(LOGOUT, () => HttpResponse.json({}, { status: 200 })));
    expect(await failureOf(logoutRequest(createApiClient()))).toEqual({ kind: 'invalid-response', status: 200 });
  });
});

describe('parseLoginSuccess', () => {
  it('로그인·Refresh 공통 본문 검사: 200이 아니면 던진다', () => {
    expect(() => parseLoginSuccess(LOGIN_SUCCESS, 201)).toThrow();
    expect(parseLoginSuccess(LOGIN_SUCCESS, 200)).toEqual({ memberId: 7, role: 'USER' });
  });
});

// FE-T074: 모든 기기 로그아웃(MB-D039). session 범위·인증 쿠키 잠금 안에서 보내고 204만 성공이다(FE-D076 (1))
describe('revokeAllSessions', () => {
  const REVOKE_ALL = '*/api/v1/members/me/sessions/revoke-all';

  function clientWithBridge() {
    const client = createApiClient();
    const fake = createFakeAuthBridge();
    client.attachAuthBridge(fake.bridge);
    return { client, stats: fake.stats };
  }

  it('POST revoke-all을 CSRF 헤더·본문 expectedMemberId와 함께 인증 쿠키 잠금 안에서 보내고 204면 끝난다(FE-D080 (1), MB-D048)', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    const seen: { csrf: string | null; contentType: string | null; body: unknown }[] = [];
    server.use(
      http.post(REVOKE_ALL, async ({ request }) => {
        seen.push({ csrf: request.headers.get('X-XSRF-TOKEN'), contentType: request.headers.get('Content-Type'), body: await request.json() });
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const { client, stats } = clientWithBridge();
    await expect(revokeAllSessions(client, 7)).resolves.toBeUndefined();
    expect(seen).toEqual([{ csrf: 't1', contentType: expect.stringContaining('application/json') as unknown as string, body: { expectedMemberId: 7 } }]);
    expect(stats.lockRuns).toBe(1);
  });

  it('session 범위라 브리지 없이 보내지 않는다', async () => {
    await expect(revokeAllSessions(createApiClient(), 7)).rejects.toThrow('AuthBridge');
  });

  it('204가 아닌 2xx는 invalid-response(성공으로 단정하지 않는다)', async () => {
    document.cookie = 'XSRF-TOKEN=t1; path=/';
    server.use(http.post(REVOKE_ALL, () => HttpResponse.json({}, { status: 200 })));
    const { client } = clientWithBridge();
    expect(await failureOf(revokeAllSessions(client, 7))).toEqual({ kind: 'invalid-response', status: 200 });
  });
});
