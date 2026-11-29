import { delay, http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { server } from '../../test/msw/server';
import { createApiClient, type AuthBridge } from './apiClient';
import { ApiError } from './apiError';
import { ApiRequestError } from './requestOptions';

// FE-T061(공통 Client): 인증 쿠키를 바꿀 수 있는 화면 요청의 잠금 경계(FE-D061). 잠금은 CSRF 읽기~응답 수신만,
// 401 복구는 잠금을 놓은 뒤, GET 재요청은 다시 잠금 안. 잠금 옵션이 있는데 잠금 메서드가 없으면 보내지 않는다.

const ME = '*/api/v1/members/me';
const CSRF = '*/api/v1/auth/csrf';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const problem = (status: number, code: string) => HttpResponse.json({ status, code }, { status, headers: PROBLEM });

/** 테스트용 잠금: 잡혀 있는지·획득 횟수를 기록하고, 대기를 붙잡거나 보유 상한을 흉내 낸다. */
function lockRunner() {
  const state = { held: false, acquisitions: 0, waits: 0 };
  let gate: Promise<void> | null = null;
  let openGate: () => void = () => undefined;
  let hold: AbortController | null = null;
  const run = async <T>(send: (lockSignal: AbortSignal | undefined) => Promise<T>, signal: AbortSignal | undefined): Promise<T> => {
    state.waits += 1;
    if (gate !== null) {
      const waiting = gate;
      await new Promise<void>((resolve, reject) => {
        const onAbort = () => reject(new ApiError({ kind: 'canceled' }, { beforeSend: true }));
        if (signal?.aborted) return onAbort();
        signal?.addEventListener('abort', onAbort, { once: true });
        void waiting.then(() => {
          signal?.removeEventListener('abort', onAbort);
          resolve();
        });
      });
    }
    state.held = true;
    state.acquisitions += 1;
    hold = new AbortController();
    try {
      return await send(hold.signal);
    } finally {
      state.held = false;
    }
  };
  return {
    state,
    run: vi.fn(run) as unknown as NonNullable<AuthBridge['runWithAuthLock']>,
    blockNext() {
      gate = new Promise<void>((resolve) => {
        openGate = () => {
          gate = null;
          resolve();
        };
      });
    },
    open: () => openGate(),
    expireHold: () => hold?.abort(new DOMException('hold timeout', 'TimeoutError')),
    /** 상한이 아닌 이유(대기 signal 취소 전파 등)로 보유 signal이 끊긴 경우. */
    abortHold: () => hold?.abort(new DOMException('aborted', 'AbortError')),
  };
}

function bridgeWith(lock: ReturnType<typeof lockRunner> | null, recover?: AuthBridge['recoverSession']) {
  let epoch = 1;
  const controllers = new Map<number, AbortController>();
  const bridge: AuthBridge = {
    currentEpoch: () => epoch,
    sessionSignal: (e) => {
      if (!controllers.has(e)) controllers.set(e, new AbortController());
      return controllers.get(e)!.signal;
    },
    recoverSession: vi.fn(recover ?? (async () => 'unavailable' as const)),
    ...(lock === null ? {} : { runWithAuthLock: lock.run }),
  };
  return {
    bridge,
    advance() {
      controllers.get(epoch)?.abort();
      epoch += 1;
    },
  };
}

async function errorOf(promise: Promise<unknown>): Promise<unknown> {
  try {
    await promise;
  } catch (error) {
    return error;
  }
  throw new Error('요청이 성공했다');
}

function countMe(respond: () => Response | Promise<Response>, method: 'get' | 'patch' = 'get') {
  const calls = { count: 0, csrf: [] as (string | null)[], heldAtSend: [] as boolean[] };
  return {
    calls,
    install(lock?: ReturnType<typeof lockRunner>) {
      server.use(
        http[method](ME, ({ request }) => {
          calls.count += 1;
          calls.csrf.push(request.headers.get('X-XSRF-TOKEN'));
          calls.heldAtSend.push(lock?.state.held ?? false);
          return respond();
        }),
      );
    },
  };
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});

describe('authCookieLock 요청 검증', () => {
  it('session 이외 범위에서는 잠금 옵션을 쓸 수 없다(보내지 않음)', async () => {
    const me = countMe(() => HttpResponse.json({}));
    me.install();
    const client = createApiClient();
    for (const authScope of ['none', 'initialization'] as const) {
      await expect(client.request({ method: 'get', path: '/v1/members/me', authScope, authCookieLock: true })).rejects.toBeInstanceOf(ApiRequestError);
    }
    expect(me.calls.count).toBe(0);
  });

  it('브리지에 잠금 메서드가 없으면 잠금 없이 보내지 않고 전송 전 오류로 끝난다', async () => {
    const me = countMe(() => HttpResponse.json({}));
    me.install();
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(null).bridge);
    await expect(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true })).rejects.toBeInstanceOf(ApiRequestError);
    expect(me.calls.count).toBe(0);
  });

  it('잠금 옵션이 없는 요청은 잠금 메서드가 있어도 쓰지 않는다(기존 동작)', async () => {
    const lock = lockRunner();
    const me = countMe(() => HttpResponse.json({ ok: true }));
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock).bridge);
    await expect(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session' })).resolves.toEqual({ ok: true });
    expect(lock.state.waits).toBe(0);
    expect(me.calls.heldAtSend).toEqual([false]);
  });
});

describe('잠금 경계', () => {
  it('전송과 응답 수신은 잠금 안이고, 끝나면 잠금이 풀린다', async () => {
    const lock = lockRunner();
    const me = countMe(() => HttpResponse.json({ ok: true }));
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock).bridge);
    await expect(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true })).resolves.toEqual({ ok: true });
    expect(me.calls.heldAtSend).toEqual([true]);
    expect(lock.state).toMatchObject({ held: false, acquisitions: 1 });
  });

  it('CSRF 토큰은 잠금을 얻은 뒤의 최신 값을 쓴다', async () => {
    const lock = lockRunner();
    lock.blockNext();
    const me = countMe(() => HttpResponse.json({ ok: true }), 'patch');
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock).bridge);
    const pending = client.request({ method: 'patch', path: '/v1/members/me', authScope: 'session', authCookieLock: true, data: {} });
    await delay(10);
    document.cookie = 'XSRF-TOKEN=t2; path=/'; // 기다리는 동안 다른 탭이 토큰을 갱신했다
    lock.open();
    await expect(pending).resolves.toEqual({ ok: true });
    expect(me.calls.csrf).toEqual(['t2']);
  });

  it('401 복구는 잠금을 놓은 뒤 부르고, GET 재요청은 잠금을 다시 얻어 보낸다', async () => {
    const lock = lockRunner();
    const heldDuringRecover: boolean[] = [];
    let n = 0;
    const me = countMe(() => (n++ === 0 ? problem(401, 'AUTH_UNAUTHENTICATED') : HttpResponse.json({ ok: true })));
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(
      bridgeWith(lock, async () => {
        heldDuringRecover.push(lock.state.held);
        return 'usable';
      }).bridge,
    );
    await expect(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true })).resolves.toEqual({ ok: true });
    expect(heldDuringRecover).toEqual([false]);
    expect(me.calls.heldAtSend).toEqual([true, true]);
    expect(lock.state).toMatchObject({ held: false, acquisitions: 2 });
  });

  it('PATCH는 401 뒤 인증을 갱신해도 다시 보내지 않는다', async () => {
    const lock = lockRunner();
    const me = countMe(() => problem(401, 'AUTH_UNAUTHENTICATED'), 'patch');
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock, async () => 'usable').bridge);
    const error = await errorOf(client.request({ method: 'patch', path: '/v1/members/me', authScope: 'session', authCookieLock: true, data: {} }));
    expect((error as ApiError).failure).toEqual({ kind: 'session-renewed' });
    expect(me.calls.count).toBe(1);
    expect(lock.state).toMatchObject({ held: false, acquisitions: 1 });
  });

  it('복구 사이에 세대가 바뀌면 GET 재요청을 보내지 않는다(재요청 전 검사)', async () => {
    const lock = lockRunner();
    const me = countMe(() => problem(401, 'AUTH_UNAUTHENTICATED'));
    me.install(lock);
    const client = createApiClient();
    const holder: { advance?: () => void } = {};
    const b = bridgeWith(lock, async () => {
      holder.advance?.();
      return 'usable';
    });
    holder.advance = b.advance;
    client.attachAuthBridge(b.bridge);
    const error = await errorOf(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true }));
    expect((error as ApiError).failure).toEqual({ kind: 'canceled' });
    expect(me.calls.count).toBe(1);
  });
});

describe('잠금 대기 중 취소', () => {
  it('대기 중 세대가 바뀌면 잠금을 얻어도 보내지 않고 전송 전 취소로 끝난다', async () => {
    const lock = lockRunner();
    lock.blockNext();
    const me = countMe(() => HttpResponse.json({ ok: true }));
    me.install(lock);
    const client = createApiClient();
    const b = bridgeWith(lock);
    client.attachAuthBridge(b.bridge);
    const pending = errorOf(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true }));
    await delay(10);
    b.advance();
    lock.open();
    const error = (await pending) as ApiError;
    expect(error.failure).toEqual({ kind: 'canceled' });
    expect(error.beforeSend).toBe(true);
    expect(me.calls.count).toBe(0);
    expect(lock.state.held).toBe(false);
  });

  it('대기 중 호출자가 취소하면 보내지 않는다', async () => {
    const lock = lockRunner();
    lock.blockNext();
    const me = countMe(() => HttpResponse.json({ ok: true }));
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock).bridge);
    const controller = new AbortController();
    const pending = errorOf(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true, signal: controller.signal }));
    await delay(10);
    controller.abort();
    const error = (await pending) as ApiError;
    expect(error.failure).toEqual({ kind: 'canceled' });
    lock.open();
    await delay(10);
    expect(me.calls.count).toBe(0);
    expect(lock.state.held).toBe(false);
  });

  it('잠금 대기 초과(잠금 메서드가 던진 timeout·beforeSend)는 그대로 전송 전 실패다', async () => {
    const me = countMe(() => HttpResponse.json({ ok: true }));
    me.install();
    const client = createApiClient();
    const { bridge } = bridgeWith(null);
    client.attachAuthBridge({ ...bridge, runWithAuthLock: async () => Promise.reject(new ApiError({ kind: 'timeout' }, { beforeSend: true })) });
    const error = (await errorOf(client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true }))) as ApiError;
    expect(error.failure).toEqual({ kind: 'timeout' });
    expect(error.beforeSend).toBe(true);
    expect(me.calls.count).toBe(0);
  });
});

describe('보유 상한(전송 전·후 구분)', () => {
  it('전송을 시작한 뒤 보유 상한으로 끊기면 timeout(결과 불명, beforeSend 아님)이다', async () => {
    const lock = lockRunner();
    const me = countMe(async () => {
      await delay(200);
      return HttpResponse.json({ ok: true });
    }, 'patch');
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock).bridge);
    const pending = errorOf(client.request({ method: 'patch', path: '/v1/members/me', authScope: 'session', authCookieLock: true, data: {} }));
    await delay(30);
    lock.expireHold();
    const error = (await pending) as ApiError;
    expect(error.failure).toEqual({ kind: 'timeout' });
    expect(error.beforeSend).toBe(false);
    expect(lock.state.held).toBe(false);
  });

  it('보유 signal이 상한이 아닌 이유로 끊기면(세대 증가 전 취소 전파) timeout이 아니라 canceled다', async () => {
    const lock = lockRunner();
    const me = countMe(async () => {
      await delay(200);
      return HttpResponse.json({ ok: true });
    }, 'patch');
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock).bridge);
    const pending = errorOf(client.request({ method: 'patch', path: '/v1/members/me', authScope: 'session', authCookieLock: true, data: {} }));
    await delay(30);
    lock.abortHold();
    const error = (await pending) as ApiError;
    expect(error.failure).toEqual({ kind: 'canceled' });
    expect(lock.state.held).toBe(false);
  });

  it('전송 전(CSRF 확보 중)에 보유 상한으로 끊기면 timeout·beforeSend이고 보내지 않는다', async () => {
    document.cookie = 'XSRF-TOKEN=; path=/; expires=Thu, 01 Jan 1970 00:00:00 GMT';
    const lock = lockRunner();
    server.use(
      http.get(CSRF, async () => {
        await delay(200);
        return new HttpResponse(null, { status: 204, headers: { 'Set-Cookie': 'XSRF-TOKEN=t9; Path=/' } });
      }),
    );
    const me = countMe(() => HttpResponse.json({ ok: true }), 'patch');
    me.install(lock);
    const client = createApiClient();
    client.attachAuthBridge(bridgeWith(lock).bridge);
    const pending = errorOf(client.request({ method: 'patch', path: '/v1/members/me', authScope: 'session', authCookieLock: true, data: {} }));
    await delay(30);
    lock.expireHold();
    const error = (await pending) as ApiError;
    expect(error.failure).toEqual({ kind: 'timeout' });
    expect(error.beforeSend).toBe(true);
    expect(me.calls.count).toBe(0);
    expect(lock.state.held).toBe(false);
  });
});
