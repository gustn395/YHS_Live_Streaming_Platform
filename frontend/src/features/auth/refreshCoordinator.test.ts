import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeLocks } from '../../test/fakeLocks';
import { createApiClient, type ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { ApiRequestError } from '../../shared/api/requestOptions';
import { createAuthLock } from './authLock';
import { createAuthMarkers, REFRESH_STATE_KEY } from './authMarkers';
import { createRefreshCoordinator, type CheckResult } from './refreshCoordinator';

const ME = '*/api/v1/members/me';
const REFRESH = '*/api/v1/auth/refresh';
const PROFILE = { memberId: 7, accountType: 'LOCAL', username: 'u', email: 'e@x.io', emailVerified: true, nickname: 'n', role: 'USER', accountStatus: 'ACTIVE' };
const LOGIN_SUCCESS = { memberId: 7, role: 'USER', accessTokenExpiresAt: '2026-11-29T10:15:00Z' };
const PROBLEM = { 'Content-Type': 'application/problem+json' };

const problem = (status: number, code: string) => HttpResponse.json({ status, code }, { status, headers: PROBLEM });

interface Calls {
  me: number;
  refresh: number;
}

/** /me 응답 순서와 Refresh 응답을 정한다. 호출 수를 센다. */
function backend(meResponses: (() => Response)[], refreshResponse?: () => Response | Promise<Response>): Calls {
  const calls: Calls = { me: 0, refresh: 0 };
  server.use(
    http.get(ME, () => {
      const response = meResponses[Math.min(calls.me, meResponses.length - 1)];
      calls.me += 1;
      if (!response) throw new Error('/me 응답 없음');
      return response();
    }),
    http.post(REFRESH, () => {
      calls.refresh += 1;
      if (!refreshResponse) throw new Error('Refresh를 부르면 안 된다');
      return refreshResponse();
    }),
  );
  return calls;
}

const ok = () => HttpResponse.json(PROFILE);
const unauth = () => problem(401, 'AUTH_UNAUTHENTICATED');

function setup(options: { supported?: boolean; epoch?: () => number } = {}) {
  const markers = createAuthMarkers();
  const locks = options.supported === false ? undefined : createFakeLocks();
  const coordinator = createRefreshCoordinator({
    client: createApiClient(),
    lock: createAuthLock({ locks }),
    markers,
    currentEpoch: options.epoch ?? (() => 0),
  });
  return { coordinator, markers, locks };
}

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});

describe('인증 확인 절차 정상 경로(FE-T043)', () => {
  it('/me 200이면 Refresh 없이 principal', async () => {
    const calls = backend([ok]);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'authenticated', principal: { memberId: 7, role: 'USER' } });
    expect(calls).toEqual({ me: 1, refresh: 0 });
  });

  it('/me 401이면 Refresh → /me 다시 → principal, 진행 중 표시는 지운다', async () => {
    const calls = backend([unauth, ok], () => HttpResponse.json(LOGIN_SUCCESS));
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'authenticated', principal: { memberId: 7, role: 'USER' } });
    expect(calls).toEqual({ me: 2, refresh: 1 });
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
  });

  it('같은 세대의 동시 확인은 절차 하나를 공유한다(single-flight)', async () => {
    const calls = backend([unauth, ok], () => HttpResponse.json(LOGIN_SUCCESS));
    const { coordinator } = setup();
    const [a, b] = await Promise.all([coordinator.check({ epoch: 0 }), coordinator.check({ epoch: 0 })]);
    expect(a).toEqual(b);
    expect(calls).toEqual({ me: 2, refresh: 1 });
  });

  it('세대가 다른 확인은 이전 절차를 공유하지 않는다', async () => {
    let epoch = 0;
    const calls = backend([ok]);
    const { coordinator } = setup({ epoch: () => epoch });
    const first = coordinator.check({ epoch: 0 });
    epoch = 1;
    const second = coordinator.check({ epoch: 1 });
    expect(second).not.toBe(first);
    // 이전 세대 확인은 잠금을 얻은 뒤 세대 비교로 요청 없이 끝나고, 새 세대 확인만 /me를 부른다.
    await expect(first).resolves.toEqual({ type: 'canceled' });
    await expect(second).resolves.toMatchObject({ type: 'authenticated' });
    expect(calls.me).toBe(1);
  });

  it('잠금을 얻은 뒤 /me가 200이면(다른 탭이 이미 갱신) Refresh하지 않는다', async () => {
    const calls = backend([ok]);
    const { coordinator } = setup();
    await coordinator.check({ epoch: 0 });
    expect(calls.refresh).toBe(0);
  });

  it('Web Locks가 없으면 잠금 없이 /me만: 200이면 인증', async () => {
    const calls = backend([ok]);
    const { coordinator } = setup({ supported: false });
    await expect(coordinator.check({ epoch: 0 })).resolves.toMatchObject({ type: 'authenticated' });
    expect(calls.refresh).toBe(0);
  });

  it('Web Locks가 없고 /me 401이면 Refresh 없이 재인증 필요', async () => {
    const calls = backend([unauth]);
    const { coordinator } = setup({ supported: false });
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'reauthRequired', cause: 'locksUnsupported' });
    expect(calls.refresh).toBe(0);
  });
});

describe('인증 확인 절차 실패·결과 불명(FE-T044)', () => {
  it.each<[string, () => Response, CheckResult]>([
    ['Refresh 401 AUTH_REFRESH_INVALID → 세션 종료(알림)', () => problem(401, 'AUTH_REFRESH_INVALID'), { type: 'unauthenticated', reason: 'sessionLost', broadcast: true }],
    ['Refresh 403 DISABLED → 계정 사용 중지(알림)', () => problem(403, 'MEMBER_ACCOUNT_DISABLED'), { type: 'unauthenticated', reason: 'accountDisabled', broadcast: true }],
  ])('%s, 결과 불명 표시는 지운다', async (_name, response, expected) => {
    backend([unauth], response);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual(expected);
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
  });

  it.each<[string, () => Response]>([
    ['429', () => HttpResponse.json({ status: 429, code: 'COMMON_TOO_MANY_REQUESTS' }, { status: 429, headers: { ...PROBLEM, 'Retry-After': '30' } })],
    ['503 COMMON_RATE_LIMIT_UNAVAILABLE', () => problem(503, 'COMMON_RATE_LIMIT_UNAVAILABLE')],
    ['403 AUTH_CSRF_INVALID', () => problem(403, 'AUTH_CSRF_INVALID')],
  ])('Refresh %s → 일시 장애(결과 불명 아님, 다시 시도 가능)', async (_name, response) => {
    backend([unauth], response);
    const { coordinator, markers } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toMatchObject({ type: 'transient' });
    expect(markers.refreshBlocked()).toBe(false);
  });

  it.each<[string, () => Response | Promise<Response>]>([
    ['500', () => problem(500, 'COMMON_INTERNAL_ERROR')],
    ['503 AUTH_SESSION_STORE_UNAVAILABLE', () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')],
    ['502(ProblemDetail 아님)', () => new HttpResponse('bad gateway', { status: 502 })],
    ['2xx 형식 오류', () => HttpResponse.json({ memberId: 'x' })],
    ['network', () => HttpResponse.error()],
  ])('Refresh %s → 결과 불명, 공유 표시를 남긴다', async (_name, response) => {
    backend([unauth], response);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'refreshUnknown' });
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
  });

  it('결과 불명 표시가 있으면(다른 탭이 남긴 것 포함) Refresh를 보내지 않고 /me 401이면 재인증 필요', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    const calls = backend([unauth]);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'reauthRequired', cause: 'refreshUnknown' });
    expect(calls.refresh).toBe(0);
  });

  it('남은 진행 중 표시(탭 종료·새로고침)도 결과 불명으로 본다', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'pending');
    const calls = backend([unauth]);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'reauthRequired', cause: 'refreshUnknown' });
    expect(calls.refresh).toBe(0);
  });

  it('/me 200은 결과 불명 표시를 지우지 않는다', async () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    backend([ok]);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toMatchObject({ type: 'authenticated' });
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
  });

  it('Refresh 전 /me 실패(500)는 결과 불명이 아니라 일시 장애', async () => {
    const calls = backend([() => problem(500, 'COMMON_INTERNAL_ERROR')]);
    const { coordinator, markers } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toMatchObject({ type: 'transient' });
    expect(calls.refresh).toBe(0);
    expect(markers.refreshBlocked()).toBe(false);
  });

  it('Refresh 성공 뒤 /me 실패(503)는 결과 불명이 아니라 일시 장애이고 표시를 남기지 않는다', async () => {
    backend([unauth, () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')], () => HttpResponse.json(LOGIN_SUCCESS));
    const { coordinator, markers } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toMatchObject({ type: 'transient' });
    expect(markers.refreshBlocked()).toBe(false);
  });

  it('/me 403 DISABLED → 계정 사용 중지(알림), Refresh 없음', async () => {
    const calls = backend([() => problem(403, 'MEMBER_ACCOUNT_DISABLED')]);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'unauthenticated', reason: 'accountDisabled', broadcast: true });
    expect(calls.refresh).toBe(0);
  });

  it('진행 중 표시를 쓸 수 없으면 Refresh를 보내지 않고 재인증 필요', async () => {
    const calls = backend([unauth]);
    const markers = createAuthMarkers({
      local: { getItem: () => null, setItem: () => { throw new Error('quota'); }, removeItem: () => undefined } as unknown as Storage,
    });
    const coordinator = createRefreshCoordinator({ client: createApiClient(), lock: createAuthLock({ locks: createFakeLocks() }), markers, currentEpoch: () => 0 });
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'reauthRequired', cause: 'refreshUnknown' });
    expect(calls.refresh).toBe(0);
  });

  it('memberId가 다르면 재인증 필요', async () => {
    backend([ok]);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0, expectedMemberId: 8 })).resolves.toEqual({ type: 'reauthRequired', cause: 'memberMismatch' });
  });

  it('Refresh 응답의 memberId가 다르면 /me를 기다리지 않고 재인증 필요(FE-D049 (2))', async () => {
    const calls = backend([unauth, () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')], () =>
      HttpResponse.json({ ...LOGIN_SUCCESS, memberId: 8 }),
    );
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0, expectedMemberId: 7 })).resolves.toEqual({ type: 'reauthRequired', cause: 'memberMismatch' });
    expect(calls).toEqual({ me: 1, refresh: 1 });
  });

  it('allowRefresh=false면 /me 401에서 Refresh 없이 끝난다(로그인 알림 확인, FE-D051 (1))', async () => {
    const calls = backend([unauth]);
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0, allowRefresh: false })).resolves.toEqual({ type: 'transient', failure: expect.objectContaining({ kind: 'http', status: 401 }) });
    expect(calls.refresh).toBe(0);
  });

  it('Refresh 허용 확인은 진행 중인 Refresh 불허 확인 결과를 재사용하지 않고 뒤이어 실행한다(CodeRabbit)', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((r) => (release = r));
    let meCalls = 0;
    let refreshCalls = 0;
    server.use(
      http.get(ME, async () => {
        meCalls += 1;
        if (meCalls === 1) await gate;
        return meCalls <= 2 ? unauth() : ok();
      }),
      http.post(REFRESH, () => {
        refreshCalls += 1;
        return HttpResponse.json(LOGIN_SUCCESS);
      }),
    );
    const { coordinator } = setup();
    const weak = coordinator.check({ epoch: 0, allowRefresh: false });
    const strong = coordinator.check({ epoch: 0 });
    const weakAgain = coordinator.check({ epoch: 0, allowRefresh: false });
    expect(strong).not.toBe(weak);
    release();
    await expect(weak).resolves.toMatchObject({ type: 'transient' });
    await expect(strong).resolves.toEqual({ type: 'authenticated', principal: { memberId: 7, role: 'USER' } });
    await weakAgain;
    expect(refreshCalls).toBe(1);
  });

  it('Refresh 전송 전 CSRF 확보 실패는 결과 불명이 아니라 일시 장애다(CodeRabbit)', async () => {
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
    let refreshCalls = 0;
    server.use(
      http.get(ME, () => unauth()),
      http.get('*/api/v1/auth/csrf', () => HttpResponse.error()),
      http.post(REFRESH, () => {
        refreshCalls += 1;
        return HttpResponse.json(LOGIN_SUCCESS);
      }),
    );
    const { coordinator, markers } = setup();
    await expect(coordinator.check({ epoch: 0 })).resolves.toMatchObject({ type: 'transient' });
    expect(refreshCalls).toBe(0);
    expect(markers.refreshBlocked()).toBe(false);
  });

  it.each<[string, Error, CheckResult['type']]>([
    ['요청 검증 실패(ApiRequestError, 전송 전)', new ApiRequestError('bad path'), 'transient'],
    ['예상 밖 예외(서버 상태 미확인)', new Error('boom'), 'refreshUnknown'],
  ])('Refresh가 ApiError가 아닌 %s로 끝나면 %s', async (_name, thrown, expected) => {
    const client: ApiClient = {
      attachAuthBridge: () => () => undefined,
      obtainCsrfToken: () => Promise.reject(new Error('쓰지 않는다')),
      request: (req) => {
        if (req.path === '/v1/members/me') return Promise.reject(new ApiError({ kind: 'http', status: 401, problem: { code: 'AUTH_UNAUTHENTICATED', fieldErrors: [] } }));
        return Promise.reject(thrown);
      },
    };
    const markers = createAuthMarkers();
    const coordinator = createRefreshCoordinator({ client, lock: createAuthLock({ locks: createFakeLocks() }), markers, currentEpoch: () => 0 });
    await expect(coordinator.check({ epoch: 0 })).resolves.toMatchObject({ type: expected });
    expect(markers.refreshBlocked()).toBe(expected === 'refreshUnknown');
  });

  it('앞선 /me 전용 확인이 거부돼도 Refresh 확인은 이어서 실행한다', async () => {
    let calls = 0;
    const client: ApiClient = {
      attachAuthBridge: () => () => undefined,
      obtainCsrfToken: () => Promise.reject(new Error('쓰지 않는다')),
      request: () => {
        calls += 1;
        return Promise.resolve({ memberId: 7, role: 'USER' } as never);
      },
    };
    const lock = { supported: true, run: vi.fn() } as unknown as ReturnType<typeof createAuthLock>;
    vi.mocked(lock.run).mockRejectedValueOnce(new Error('first failed')).mockImplementation(async (fn) => ({ status: 'acquired', value: await fn({ signal: new AbortController().signal }) }));
    const coordinator = createRefreshCoordinator({ client, lock, markers: createAuthMarkers(), currentEpoch: () => 0 });
    const weak = coordinator.check({ epoch: 0, allowRefresh: false });
    const strong = coordinator.check({ epoch: 0 });
    await expect(weak).rejects.toThrow('first failed');
    await expect(strong).resolves.toMatchObject({ type: 'authenticated' });
    expect(calls).toBe(1);
  });

  it('memberId가 같고 role만 다르면 인증(principal 갱신은 호출자)', async () => {
    server.use(http.get(ME, () => HttpResponse.json({ ...PROFILE, role: 'ADMIN' })));
    const { coordinator } = setup();
    await expect(coordinator.check({ epoch: 0, expectedMemberId: 7 })).resolves.toEqual({ type: 'authenticated', principal: { memberId: 7, role: 'ADMIN' } });
  });

  it('잠금을 얻었을 때 세대가 바뀌었으면 요청 없이 중단', async () => {
    const calls = backend([ok]);
    const { coordinator } = setup({ epoch: () => 1 });
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'canceled' });
    expect(calls.me).toBe(0);
  });

  it('Refresh 직전에 세대가 바뀌었으면 Refresh를 보내지 않는다', async () => {
    let epoch = 0;
    server.use(
      http.get(ME, () => {
        epoch = 1;
        return unauth();
      }),
      http.post(REFRESH, () => {
        throw new Error('Refresh를 부르면 안 된다');
      }),
    );
    const { coordinator } = setup({ epoch: () => epoch });
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'canceled' });
  });

  it('잠금 대기 시간이 넘으면 일시 장애(Refresh 미전송이라 결과 불명 아님)', async () => {
    backend([ok]);
    const markers = createAuthMarkers();
    const coordinator = createRefreshCoordinator({
      client: createApiClient(),
      lock: { supported: true, run: () => Promise.resolve({ status: 'wait-timeout' as const }) },
      markers,
      currentEpoch: () => 0,
    });
    await expect(coordinator.check({ epoch: 0 })).resolves.toEqual({ type: 'transient', failure: { kind: 'lock-timeout' } });
    expect(markers.refreshBlocked()).toBe(false);
  });
});
