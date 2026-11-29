import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeLocks } from '../../test/fakeLocks';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { REAUTH_KEY, REFRESH_STATE_KEY } from './authMarkers';
import { AuthInitFailure, createMemberAuthAdapter } from './memberAuthAdapter';

const ME = '*/api/v1/members/me';
const REFRESH = '*/api/v1/auth/refresh';
const VERIFY = '*/api/v1/auth/otp/verify';
const LOGOUT = '*/api/v1/auth/logout';
const PROFILE = { memberId: 7, accountType: 'LOCAL', username: 'u', email: 'e@x.io', emailVerified: true, nickname: 'n', role: 'USER', accountStatus: 'ACTIVE' };
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const problem = (status: number, code: string) => HttpResponse.json({ status, code }, { status, headers: PROBLEM });

function make(...args: [LockManager | undefined] | []) {
  const locks = args.length === 0 ? (createFakeLocks() as unknown as LockManager) : args[0];
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: createApiClient(), locks, Channel: fake.Channel });
  return { adapter, fake };
}

async function init(adapter: ReturnType<typeof make>['adapter']) {
  return adapter.initialize({ signal: new AbortController().signal, epoch: 0 });
}

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});

// FE-T052·FE-T043·FE-T044: 앱 시작 복원(FE-D045·FE-D048·FE-D049)
describe('memberAuthAdapter.initialize', () => {
  it('/me 200이면 인증', async () => {
    server.use(http.get(ME, () => HttpResponse.json(PROFILE)));
    await expect(init(make().adapter)).resolves.toEqual({ authenticated: true, principal: { memberId: 7, role: 'USER' } });
  });

  it('재인증 필요 표시가 있으면 /me·Refresh 없이 reauthRequired', async () => {
    sessionStorage.setItem(REAUTH_KEY, '1');
    server.use(
      http.get(ME, () => {
        throw new Error('부르면 안 된다');
      }),
    );
    await expect(init(make().adapter)).resolves.toEqual({ authenticated: false, reason: 'reauthRequired' });
  });

  it('Refresh 401이면 미인증(initial)이고 세션 상실 알림을 보낸다', async () => {
    server.use(
      http.get(ME, () => problem(401, 'AUTH_UNAUTHENTICATED')),
      http.post(REFRESH, () => problem(401, 'AUTH_REFRESH_INVALID')),
    );
    const { adapter, fake } = make();
    const detach = adapter.lifecycle.attach({ currentEpoch: () => 0 }, () => undefined);
    await expect(init(adapter)).resolves.toEqual({ authenticated: false });
    expect(fake.posted).toMatchObject([{ type: 'session-lost', reason: 'sessionLost' }]);
    detach();
  });

  it('/me 403 DISABLED이면 accountDisabled', async () => {
    server.use(http.get(ME, () => problem(403, 'MEMBER_ACCOUNT_DISABLED')));
    await expect(init(make().adapter)).resolves.toEqual({ authenticated: false, reason: 'accountDisabled' });
  });

  it('결과 불명 표시가 있고 /me 401이면 재인증 필요로 끝나고 표시를 남긴다', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    server.use(http.get(ME, () => problem(401, 'AUTH_UNAUTHENTICATED')));
    await expect(init(make().adapter)).resolves.toEqual({ authenticated: false, reason: 'reauthRequired' });
    expect(sessionStorage.getItem(REAUTH_KEY)).toBe('1');
  });

  it('Refresh 결과 불명이면 초기화 오류(refresh-unknown)', async () => {
    server.use(http.get(ME, () => problem(401, 'AUTH_UNAUTHENTICATED')), http.post(REFRESH, () => problem(500, 'COMMON_INTERNAL_ERROR')));
    const error = await init(make().adapter).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(AuthInitFailure);
    expect((error as AuthInitFailure).initError).toEqual({ kind: 'refresh-unknown' });
  });

  it('일시 장애(/me 503)는 원래 ApiError로 실패한다(initError 분류는 기존대로)', async () => {
    server.use(http.get(ME, () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')));
    const error = await init(make().adapter).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
  });

  it('Web Locks가 없고 /me 401이면 재인증 필요', async () => {
    server.use(http.get(ME, () => problem(401, 'AUTH_UNAUTHENTICATED')));
    await expect(init(make(undefined).adapter)).resolves.toEqual({ authenticated: false, reason: 'reauthRequired' });
  });
});

// FE-T049·FE-T051: 잠금 안의 로그아웃·OTP 확인(FE-D046·FE-D052)
describe('memberAuthAdapter.lifecycle', () => {
  it('OTP 확인은 잠금 안에서 보내고 principal을 돌려준다', async () => {
    const locks = createFakeLocks();
    server.use(http.post(VERIFY, () => HttpResponse.json({ memberId: 7, role: 'USER', accessTokenExpiresAt: '2026-11-29T10:15:00Z' })));
    const { adapter } = make(locks as unknown as LockManager);
    await expect(adapter.lifecycle.verifyOtp('0420')).resolves.toEqual({ memberId: 7, role: 'USER' });
    expect(locks.requests).toHaveLength(1);
  });

  it('로그아웃은 잠금 안에서 보내고 204면 ok', async () => {
    const locks = createFakeLocks();
    server.use(http.post(LOGOUT, () => new HttpResponse(null, { status: 204 })));
    const { adapter } = make(locks as unknown as LockManager);
    await expect(adapter.lifecycle.logout()).resolves.toEqual({ ok: true });
    expect(locks.requests).toHaveLength(1);
  });

  it('로그아웃 503은 실패(성공으로 단정하지 않음)', async () => {
    server.use(http.post(LOGOUT, () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')));
    await expect(make().adapter.lifecycle.logout()).resolves.toMatchObject({ ok: false });
  });

  it('Web Locks가 없어도 명시적 로그아웃·OTP 확인은 잠금 없이 보낸다', async () => {
    server.use(http.post(LOGOUT, () => new HttpResponse(null, { status: 204 })));
    await expect(make(undefined).adapter.lifecycle.logout()).resolves.toEqual({ ok: true });
  });
});
