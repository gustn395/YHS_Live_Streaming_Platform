import { act, render, screen, waitFor } from '@testing-library/react';
import { useEffect } from 'react';
import { delay, http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeLocks, type FakeLockManager } from '../../test/fakeLocks';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createApiClient, type ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { ApiRequestError } from '../../shared/api/requestOptions';
import { AUTH_CHANNEL_NAME } from './authChannel';
import { AUTH_LOCK_NAME } from './authLock';
import { AuthProvider } from './AuthProvider';
import type { AuthAdapter } from './authAdapter';
import { createMemberAuthAdapter } from './memberAuthAdapter';
import { useAuth } from './useAuth';

// FE-T061(인증 쪽): 화면 요청의 인증 쿠키 잠금(FE-D061)이 기존 공통 잠금(FE-D046)과 실제로 직렬화되는지,
// Web Locks 미지원 예외와 잠금 메서드 누락을 구분하는지.

const ME = '*/api/v1/members/me';
const profile = () => ({ memberId: 7, accountType: 'LOCAL', username: 'u', email: 'e@x.io', emailVerified: true, nickname: 'n', role: 'USER', accountStatus: 'ACTIVE' });

function StateText() {
  const { state } = useAuth();
  return <p data-testid="state">{state.status}</p>;
}

/** 인증 초기화 뒤의 `/me`(화면 요청)만 센다. */
function meHandler() {
  const calls = { total: 0, after: 0, ready: false };
  server.use(
    http.get(ME, () => {
      calls.total += 1;
      if (calls.ready) calls.after += 1;
      return HttpResponse.json(profile());
    }),
  );
  return calls;
}

async function renderWith(locks: FakeLockManager | undefined): Promise<ApiClient> {
  const fake = createFakeBroadcastChannelClass();
  const client = createApiClient();
  const adapter = createMemberAuthAdapter({ client, locks: locks as unknown as LockManager | undefined, Channel: fake.Channel });
  render(
    <AuthProvider adapter={adapter} client={client}>
      <StateText />
    </AuthProvider>,
  );
  await waitFor(() => expect(screen.getByTestId('state').textContent).toBe('authenticated'));
  return client;
}

/** 다른 탭이 공통 잠금을 쥔 것처럼 잠금을 잡고, release()로 놓는다. */
function holdLockFromOtherTab(locks: FakeLockManager) {
  let release: () => void = () => undefined;
  const released = new Promise<void>((resolve) => {
    release = resolve;
  });
  void locks.request(AUTH_LOCK_NAME, { mode: 'exclusive' }, () => released);
  return { release };
}

const profileRequest = (client: ApiClient) => client.request({ method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true });

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});

describe('화면 요청과 공통 인증 잠금의 실제 직렬화(FE-T061)', () => {
  it('다른 탭이 공통 잠금을 쥐고 있으면 프로필 요청은 놓을 때까지 보내지 않는다', async () => {
    const locks = createFakeLocks();
    const calls = meHandler();
    const client = await renderWith(locks);
    calls.ready = true;
    const other = holdLockFromOtherTab(locks);
    const pending = profileRequest(client);
    await delay(30);
    expect(calls.after).toBe(0);
    const state = await locks.query();
    expect(state.pending?.map((l) => l.name)).toContain(AUTH_LOCK_NAME);
    other.release();
    await expect(pending).resolves.toEqual(profile());
    expect(calls.after).toBe(1);
    const after = await locks.query();
    expect(after.held).toEqual([]);
  });

  it('잠금 대기 중 인증이 끝나면(다른 탭 로그아웃) 보내지 않고 전송 전 취소로 끝난다', async () => {
    const locks = createFakeLocks();
    const calls = meHandler();
    const fake = createFakeBroadcastChannelClass();
    const client = createApiClient();
    const adapter = createMemberAuthAdapter({ client, locks: locks as unknown as LockManager, Channel: fake.Channel });
    render(
      <AuthProvider adapter={adapter} client={client}>
        <StateText />
      </AuthProvider>,
    );
    await waitFor(() => expect(screen.getByTestId('state').textContent).toBe('authenticated'));
    calls.ready = true;
    const other = holdLockFromOtherTab(locks);
    const pending = profileRequest(client).catch((error: unknown) => error);
    await delay(10);
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'logout', id: crypto.randomUUID(), sender: 'other-tab' }));
    expect(screen.getByTestId('state').textContent).toBe('unauthenticated');
    const error = (await pending) as ApiError;
    expect(error).toBeInstanceOf(ApiError);
    expect(error.failure.kind).toBe('canceled');
    expect(error.beforeSend).toBe(true);
    other.release();
    await delay(10);
    expect(calls.after).toBe(0);
  });

  it('같은 탭의 로그아웃(기존 쿠키 변경 요청)이 잠금을 쥔 동안 프로필 요청은 보내지 않고, 로그아웃 뒤에는 세대가 바뀌어 보내지 않는다', async () => {
    const locks = createFakeLocks();
    const calls = meHandler();
    const events: string[] = [];
    let releaseLogout: () => void = () => undefined;
    server.use(
      http.post('*/api/v1/auth/logout', async () => {
        events.push('logout-start');
        await new Promise<void>((resolve) => {
          releaseLogout = resolve;
        });
        events.push('logout-end');
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const fake = createFakeBroadcastChannelClass();
    const client = createApiClient();
    const adapter = createMemberAuthAdapter({ client, locks: locks as unknown as LockManager, Channel: fake.Channel });
    const grabbed: { logout: (() => Promise<unknown>) | null } = { logout: null };
    function Grab() {
      const auth = useAuth();
      useEffect(() => {
        grabbed.logout = auth.logout;
      });
      return <p data-testid="state">{auth.state.status}</p>;
    }
    render(
      <AuthProvider adapter={adapter} client={client}>
        <Grab />
      </AuthProvider>,
    );
    await waitFor(() => expect(screen.getByTestId('state').textContent).toBe('authenticated'));
    calls.ready = true;
    const loggingOut = grabbed.logout!();
    await waitFor(() => expect(events).toEqual(['logout-start']));
    const pending = profileRequest(client).catch((error: unknown) => error);
    await delay(20);
    expect(calls.after).toBe(0); // 로그아웃이 잠금을 쥔 동안 기다린다
    releaseLogout();
    await loggingOut;
    const error = (await pending) as ApiError;
    expect(error.failure.kind).toBe('canceled');
    expect(calls.after).toBe(0);
    expect((await locks.query()).held).toEqual([]);
  });

  it('PATCH도 다른 탭이 공통 잠금을 쥔 동안 보내지 않고, 놓으면 잠금을 얻은 뒤의 CSRF로 보낸다', async () => {
    const locks = createFakeLocks();
    meHandler();
    const patches: (string | null)[] = [];
    server.use(
      http.patch(ME, ({ request }) => {
        patches.push(request.headers.get('X-XSRF-TOKEN'));
        return HttpResponse.json(profile());
      }),
    );
    const client = await renderWith(locks);
    const other = holdLockFromOtherTab(locks);
    const pending = client.request({ method: 'patch', path: '/v1/members/me', authScope: 'session', authCookieLock: true, data: { nickname: 'n' } });
    await delay(30);
    expect(patches).toEqual([]);
    document.cookie = 'XSRF-TOKEN=t2; path=/';
    other.release();
    await expect(pending).resolves.toEqual(profile());
    expect(patches).toEqual(['t2']);
    expect((await locks.query()).held).toEqual([]);
  });

  it('Web Locks 미지원 환경은 FE-D046 예외대로 잠금 없이 보낸다', async () => {
    const calls = meHandler();
    const client = await renderWith(undefined);
    calls.ready = true;
    await expect(profileRequest(client)).resolves.toEqual(profile());
    expect(calls.after).toBe(1);
  });

  it('생명주기(잠금)가 없는 어댑터에서는 잠금 요청을 보내지 않는다(누락과 미지원 구분)', async () => {
    const calls = meHandler();
    const client = createApiClient();
    const adapter: AuthAdapter<unknown> = { initialize: async () => ({ authenticated: true, principal: { memberId: 7, role: 'USER' } }) };
    render(
      <AuthProvider adapter={adapter} client={client}>
        <StateText />
      </AuthProvider>,
    );
    await waitFor(() => expect(screen.getByTestId('state').textContent).toBe('authenticated'));
    calls.ready = true;
    await expect(profileRequest(client)).rejects.toBeInstanceOf(ApiRequestError);
    expect(calls.after).toBe(0);
  });
});

describe('lifecycle.runExclusive 결과 분류(FE-D061)', () => {
  it('잠금 대기 초과는 timeout·beforeSend로 던진다', async () => {
    const locks = createFakeLocks();
    holdLockFromOtherTab(locks); // 놓지 않는다
    const adapter = createMemberAuthAdapter({ client: createApiClient(), locks: locks as unknown as LockManager, Channel: createFakeBroadcastChannelClass().Channel, lockWaitMs: 20 });
    let ran = false;
    const error = await adapter.lifecycle.runExclusive(async () => {
      ran = true;
    }, undefined).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).failure).toEqual({ kind: 'timeout' });
    expect((error as ApiError).beforeSend).toBe(true);
    expect(ran).toBe(false);
  });

  it('대기 중 취소는 canceled·beforeSend로 던진다', async () => {
    const locks = createFakeLocks();
    holdLockFromOtherTab(locks);
    const adapter = createMemberAuthAdapter({ client: createApiClient(), locks: locks as unknown as LockManager, Channel: createFakeBroadcastChannelClass().Channel });
    const controller = new AbortController();
    const pending = adapter.lifecycle.runExclusive(async () => 'ran', controller.signal).catch((e: unknown) => e);
    controller.abort();
    const error = (await pending) as ApiError;
    expect(error.failure).toEqual({ kind: 'canceled' });
    expect(error.beforeSend).toBe(true);
    expect((await locks.query()).pending).toEqual([]); // 대기를 거둬들였다(잠금을 얻지 않음)
  });

  it('잠금을 얻으면 보유 상한 signal을 넘기고, 끝나면(실패해도) 잠금을 놓는다', async () => {
    const locks = createFakeLocks();
    const adapter = createMemberAuthAdapter({ client: createApiClient(), locks: locks as unknown as LockManager, Channel: createFakeBroadcastChannelClass().Channel });
    let received: AbortSignal | undefined;
    await adapter.lifecycle.runExclusive(async (lockSignal) => {
      received = lockSignal;
      expect((await locks.query()).held?.map((l) => l.name)).toEqual([AUTH_LOCK_NAME]);
    }, undefined);
    expect(received).toBeInstanceOf(AbortSignal);
    expect((await locks.query()).held).toEqual([]);
    await expect(
      adapter.lifecycle.runExclusive(async () => {
        throw new Error('boom');
      }, undefined),
    ).rejects.toThrow('boom');
    expect((await locks.query()).held).toEqual([]);
  });
});
