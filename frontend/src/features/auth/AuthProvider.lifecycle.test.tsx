import { act, render, screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { useEffect } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeLocks } from '../../test/fakeLocks';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createApiClient, type ApiClient } from '../../shared/api/apiClient';
import { AUTH_CHANNEL_NAME } from './authChannel';
import { REAUTH_KEY, REFRESH_STATE_KEY } from './authMarkers';
import { AUTH_INIT_DEADLINE_MS, AuthProvider, VISIBILITY_RECHECK_MS } from './AuthProvider';
import type { AuthState } from './authState';
import { createMemberAuthAdapter } from './memberAuthAdapter';
import { unavailableAuthAdapter } from './unavailableAuthAdapter';
import { useAuth } from './useAuth';

const ME = '*/api/v1/members/me';
const REFRESH = '*/api/v1/auth/refresh';
const LOGOUT = '*/api/v1/auth/logout';
const ITEMS = '*/api/v1/items';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const profile = (memberId = 7, role = 'USER') => ({ memberId, accountType: 'LOCAL', username: 'u', email: 'e@x.io', emailVerified: true, nickname: 'n', role, accountStatus: 'ACTIVE' });
const problem = (status: number, code: string) => HttpResponse.json({ status, code }, { status, headers: PROBLEM });
const LOGIN_SUCCESS = { memberId: 7, role: 'USER', accessTokenExpiresAt: '2026-11-29T10:15:00Z' };

let latest: ReturnType<typeof useAuth> | null = null;
function Probe() {
  const auth = useAuth();
  useEffect(() => {
    latest = auth;
  });
  const s = auth.state as AuthState<{ memberId: number; role: string }>;
  return <p data-testid="state">{s.status === 'authenticated' ? `auth:${s.principal.memberId}:${s.principal.role}:${s.epoch}` : s.status === 'unauthenticated' ? `unauth:${s.reason}:${s.epoch}` : `init:${s.initError?.kind ?? ''}`}</p>;
}
const stateText = () => screen.getByTestId('state').textContent;

function renderLifecycle(options: { locks?: boolean } = {}) {
  const fake = createFakeBroadcastChannelClass();
  const client = createApiClient();
  const adapter = createMemberAuthAdapter({ client, locks: options.locks === false ? undefined : (createFakeLocks() as unknown as LockManager), Channel: fake.Channel });
  const view = render(
    <AuthProvider adapter={adapter} client={client}>
      <Probe />
    </AuthProvider>,
  );
  return { fake, client, adapter, view };
}

/** 다른 탭이 보낸 것처럼 알림을 전달한다. */
function fromOtherTab(fake: ReturnType<typeof createFakeBroadcastChannelClass>, message: Record<string, unknown>) {
  act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { ...message, id: crypto.randomUUID(), sender: 'other-tab' }));
}

async function sessionGet(client: ApiClient) {
  return client.request({ method: 'get', path: '/v1/items', authScope: 'session' });
}

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  document.cookie = 'XSRF-TOKEN=t1; path=/';
  latest = null;
});
afterEach(() => {
  vi.useRealTimers();
});

describe('AuthProvider 인증 생명주기', () => {
  it('초기화 Deadline은 60초다(잠금 대기 30초 + 보유 25초 + 여유, FE-T052)', () => {
    expect(AUTH_INIT_DEADLINE_MS).toBe(60_000);
    expect(VISIBILITY_RECHECK_MS).toBe(60_000);
  });

  it('앱 시작 때 /me 200이면 인증으로 복원한다(FE-D045)', async () => {
    server.use(http.get(ME, () => HttpResponse.json(profile())));
    renderLifecycle();
    await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
  });

  it('재인증 필요 표시가 있으면 복원하지 않는다(FE-D049)', async () => {
    sessionStorage.setItem(REAUTH_KEY, '1');
    server.use(http.get(ME, () => HttpResponse.json(profile())));
    renderLifecycle();
    await waitFor(() => expect(stateText()).toBe('unauth:reauthRequired:0'));
  });

  describe('사용 중 session 401 자동 복구(FE-T045·FE-T048)', () => {
    it('Refresh 성공이면 GET을 1회 다시 보내고 인증을 유지한다', async () => {
      let meCalls = 0;
      let items = 0;
      server.use(
        http.get(ME, () => (meCalls++ === 1 ? problem(401, 'AUTH_UNAUTHENTICATED') : HttpResponse.json(profile()))),
        http.post(REFRESH, () => HttpResponse.json(LOGIN_SUCCESS)),
        http.get(ITEMS, () => (items++ === 0 ? problem(401, 'AUTH_UNAUTHENTICATED') : HttpResponse.json({ ok: true }))),
      );
      const { client } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      await expect(sessionGet(client)).resolves.toEqual({ ok: true });
      expect(stateText()).toBe('auth:7:USER:1');
    });

    it('Refresh 401이면 세션 상실로 끝나고 다른 탭에 세션 상실 알림을 보낸다', async () => {
      let meCalls = 0;
      server.use(
        http.get(ME, () => (meCalls++ === 0 ? HttpResponse.json(profile()) : problem(401, 'AUTH_UNAUTHENTICATED'))),
        http.post(REFRESH, () => problem(401, 'AUTH_REFRESH_INVALID')),
        http.get(ITEMS, () => problem(401, 'AUTH_UNAUTHENTICATED')),
      );
      const { client, fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      await expect(sessionGet(client)).rejects.toBeTruthy();
      await waitFor(() => expect(stateText()).toBe('unauth:sessionLost:2'));
      expect(fake.posted).toMatchObject([{ type: 'session-lost', reason: 'sessionLost' }]);
    });

    it('memberId가 다르면 재인증 필요, 표시를 남기고 알림은 보내지 않는다', async () => {
      let meCalls = 0;
      server.use(
        http.get(ME, () => HttpResponse.json(profile(meCalls++ === 0 ? 7 : 8))),
        http.get(ITEMS, () => problem(401, 'AUTH_UNAUTHENTICATED')),
      );
      const { client, fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      await expect(sessionGet(client)).rejects.toBeTruthy();
      await waitFor(() => expect(stateText()).toBe('unauth:reauthRequired:2'));
      expect(sessionStorage.getItem(REAUTH_KEY)).toBe('1');
      expect(fake.posted).toEqual([]);
    });

    it('Refresh 결과 불명이면 인증 상태를 유지하고 표시를 남긴다', async () => {
      let meCalls = 0;
      server.use(
        http.get(ME, () => (meCalls++ === 0 ? HttpResponse.json(profile()) : problem(401, 'AUTH_UNAUTHENTICATED'))),
        http.post(REFRESH, () => problem(500, 'COMMON_INTERNAL_ERROR')),
        http.get(ITEMS, () => problem(401, 'AUTH_UNAUTHENTICATED')),
      );
      const { client, fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      await expect(sessionGet(client)).rejects.toBeTruthy();
      expect(stateText()).toBe('auth:7:USER:1');
      expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
      expect(fake.posted).toEqual([]);
    });
  });

  describe('다른 탭 알림(FE-T048)', () => {
    it('로그아웃 알림을 받으면 signedOut으로 끝난다', async () => {
      server.use(http.get(ME, () => HttpResponse.json(profile())));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      fromOtherTab(fake, { type: 'logout' });
      expect(stateText()).toBe('unauth:signedOut:2');
      expect(fake.posted).toEqual([]); // 다시 보내지 않는다
    });

    it('세션 상실(accountDisabled) 알림을 받으면 그 사유로 끝난다', async () => {
      server.use(http.get(ME, () => HttpResponse.json(profile())));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      fromOtherTab(fake, { type: 'session-lost', reason: 'accountDisabled' });
      expect(stateText()).toBe('unauth:accountDisabled:2');
    });

    it('재인증 필요 탭은 세션 상실 알림으로 표시를 지우지 않는다', async () => {
      sessionStorage.setItem(REAUTH_KEY, '1');
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('unauth:reauthRequired:0'));
      fromOtherTab(fake, { type: 'session-lost', reason: 'sessionLost' });
      expect(stateText()).toBe('unauth:reauthRequired:0');
      expect(sessionStorage.getItem(REAUTH_KEY)).toBe('1');
    });

    it('로그인 알림: 같은 memberId면 세대 유지·principal 갱신(role)', async () => {
      let meCalls = 0;
      server.use(http.get(ME, () => HttpResponse.json(profile(7, meCalls++ === 0 ? 'USER' : 'ADMIN'))));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      fromOtherTab(fake, { type: 'login' });
      await waitFor(() => expect(stateText()).toBe('auth:7:ADMIN:1'));
    });

    it('로그인 알림: 다른 memberId면 재인증 필요', async () => {
      let meCalls = 0;
      server.use(http.get(ME, () => HttpResponse.json(profile(meCalls++ === 0 ? 7 : 9))));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      fromOtherTab(fake, { type: 'login' });
      await waitFor(() => expect(stateText()).toBe('unauth:reauthRequired:2'));
    });

    it('로그인 알림: 미인증 탭은 /me로 확인해 인증된다', async () => {
      let meCalls = 0;
      server.use(
        http.get(ME, () => (meCalls++ === 0 ? problem(401, 'AUTH_UNAUTHENTICATED') : HttpResponse.json(profile()))),
        http.post(REFRESH, () => problem(401, 'AUTH_REFRESH_INVALID')),
      );
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('unauth:initial:0'));
      fromOtherTab(fake, { type: 'login' });
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
    });

    it('로그인 알림: 재인증 필요 탭은 복원하지 않는다', async () => {
      sessionStorage.setItem(REAUTH_KEY, '1');
      const meCalls = { count: 0 };
      server.use(
        http.get(ME, () => {
          meCalls.count += 1;
          return HttpResponse.json(profile());
        }),
      );
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('unauth:reauthRequired:0'));
      fromOtherTab(fake, { type: 'login' });
      await new Promise((r) => setTimeout(r, 20));
      expect(stateText()).toBe('unauth:reauthRequired:0');
      expect(meCalls.count).toBe(0);
    });

    it('로그인 알림: 인증 탭은 재인증 필요 표시(저장소 읽기 실패 등)와 관계없이 /me로 확인한다', async () => {
      let meCalls = 0;
      server.use(http.get(ME, () => HttpResponse.json(profile(7, meCalls++ === 0 ? 'USER' : 'ADMIN'))));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      sessionStorage.setItem(REAUTH_KEY, '1'); // 읽기 실패 환경에서는 표시가 늘 "있음"으로 읽힌다
      fromOtherTab(fake, { type: 'login' });
      await waitFor(() => expect(stateText()).toBe('auth:7:ADMIN:1'));
    });

    it('로그인 알림: 미인증 탭은 /me만 확인하고 401이면 Refresh하지 않는다', async () => {
      let meCalls = 0;
      let refreshCalls = 0;
      server.use(
        http.get(ME, () => {
          meCalls += 1;
          return problem(401, 'AUTH_UNAUTHENTICATED');
        }),
        http.post(REFRESH, () => {
          refreshCalls += 1;
          return problem(401, 'AUTH_REFRESH_INVALID');
        }),
      );
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('unauth:initial:0'));
      const refreshBefore = refreshCalls;
      fromOtherTab(fake, { type: 'login' });
      // 앱 시작 /me 1번(→ Refresh 401로 미인증) + 로그인 알림 확인 /me 1번
      await waitFor(() => expect(meCalls).toBe(2));
      await new Promise((r) => setTimeout(r, 20));
      expect(refreshCalls).toBe(refreshBefore);
      expect(stateText()).toBe('unauth:initial:0');
    });

    it('로그인 알림: 미인증 탭의 /me가 403 DISABLED(쿠키 삭제 확정)면 세션 상실 알림을 보낸다(CodeRabbit)', async () => {
      let meCalls = 0;
      server.use(
        http.get(ME, () => (meCalls++ === 0 ? problem(401, 'AUTH_UNAUTHENTICATED') : problem(403, 'MEMBER_ACCOUNT_DISABLED'))),
        http.post(REFRESH, () => problem(401, 'AUTH_REFRESH_INVALID')),
      );
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('unauth:initial:0'));
      const before = fake.posted.length;
      fromOtherTab(fake, { type: 'login' });
      await waitFor(() => expect(fake.posted.slice(before)).toMatchObject([{ type: 'session-lost', reason: 'accountDisabled' }]));
    });

    it('로그인 알림 확인 중 로그아웃 알림이 오면 늦은 /me 200으로 인증하지 않는다(Web Locks 미지원, CodeRabbit)', async () => {
      let release: () => void = () => undefined;
      const gate = new Promise<void>((r) => (release = r));
      let meCalls = 0;
      server.use(
        http.get(ME, async () => {
          meCalls += 1;
          // 첫 /me는 재인증 표시를 남기지 않는 미인증(계정 사용 중지)으로 끝낸다
          if (meCalls === 1) return problem(403, 'MEMBER_ACCOUNT_DISABLED');
          await gate;
          return HttpResponse.json(profile());
        }),
      );
      const { fake } = renderLifecycle({ locks: false });
      await waitFor(() => expect(stateText()).toBe('unauth:accountDisabled:0'));
      fromOtherTab(fake, { type: 'login' });
      await waitFor(() => expect(meCalls).toBe(2));
      fromOtherTab(fake, { type: 'logout' });
      release();
      await new Promise((r) => setTimeout(r, 30));
      expect(stateText()).toMatch(/^unauth:/);
    });

    it.each([
      ['로그아웃', { type: 'logout' }],
      ['세션 상실', { type: 'session-lost', reason: 'sessionLost' }],
    ])('앱 시작 확인 중 %s 알림이 오면 늦은 /me 200으로 인증하지 않는다(Web Locks 미지원, CodeRabbit)', async (_name, notice) => {
      let release: () => void = () => undefined;
      const gate = new Promise<void>((r) => (release = r));
      let meCalls = 0;
      server.use(
        http.get(ME, async () => {
          meCalls += 1;
          await gate;
          return HttpResponse.json(profile());
        }),
      );
      const { fake } = renderLifecycle({ locks: false });
      await waitFor(() => expect(meCalls).toBe(1));
      fromOtherTab(fake, notice);
      release();
      // 인증된 적이 없는 탭이므로 다른 미인증 탭처럼 사유는 initial이다(FE-D051)
      await waitFor(() => expect(stateText()).toBe('unauth:initial:0'));
      await new Promise((r) => setTimeout(r, 30));
      expect(stateText()).toBe('unauth:initial:0');
    });

    it('앱 시작 확인 중 로그아웃 뒤 로그인 알림이 오면 늦은 결과 대신 /me로 다시 확인해 연다(Web Locks 미지원)', async () => {
      let release: () => void = () => undefined;
      const gate = new Promise<void>((r) => (release = r));
      let meCalls = 0;
      server.use(
        http.get(ME, async () => {
          meCalls += 1;
          if (meCalls === 1) await gate;
          return HttpResponse.json(profile(8));
        }),
      );
      const { fake } = renderLifecycle({ locks: false });
      await waitFor(() => expect(meCalls).toBe(1));
      fromOtherTab(fake, { type: 'logout' });
      fromOtherTab(fake, { type: 'login' });
      release();
      await waitFor(() => expect(stateText()).toBe('auth:8:USER:1'));
      expect(meCalls).toBe(2);
    });

    it('앱 시작 결과가 미인증이어도 확인 중 받은 로그인 알림은 초기화 뒤 /me로 확인해 연다(Web Locks 미지원, CodeRabbit)', async () => {
      let release: () => void = () => undefined;
      const gate = new Promise<void>((r) => (release = r));
      let meCalls = 0;
      server.use(
        http.get(ME, async () => {
          meCalls += 1;
          if (meCalls === 1) {
            await gate;
            // 재인증 필요 표시를 남기지 않는 미인증(계정 사용 중지)으로 끝낸다
            return problem(403, 'MEMBER_ACCOUNT_DISABLED');
          }
          return HttpResponse.json(profile());
        }),
      );
      const { fake } = renderLifecycle({ locks: false });
      await waitFor(() => expect(meCalls).toBe(1));
      fromOtherTab(fake, { type: 'login' });
      release();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      expect(meCalls).toBe(2);
    });

    it('앱 시작 확인 중 종료 알림만 받았으면 초기화 뒤 다시 확인하지 않는다(Web Locks 미지원)', async () => {
      let release: () => void = () => undefined;
      const gate = new Promise<void>((r) => (release = r));
      let meCalls = 0;
      server.use(
        http.get(ME, async () => {
          meCalls += 1;
          await gate;
          return problem(401, 'AUTH_UNAUTHENTICATED');
        }),
      );
      const { fake } = renderLifecycle({ locks: false });
      await waitFor(() => expect(meCalls).toBe(1));
      fromOtherTab(fake, { type: 'login' });
      fromOtherTab(fake, { type: 'logout' });
      release();
      await waitFor(() => expect(stateText()).toMatch(/^unauth:/));
      await new Promise((r) => setTimeout(r, 30));
      expect(meCalls).toBe(1);
    });

    it('앱 시작 결과가 인증이어도 확인 중 받은 로그인 알림은 초기화 뒤 /me로 주체를 맞춘다(다른 회원이면 재인증 필요)', async () => {
      let release: () => void = () => undefined;
      const gate = new Promise<void>((r) => (release = r));
      let meCalls = 0;
      server.use(
        http.get(ME, async () => {
          meCalls += 1;
          if (meCalls === 1) {
            await gate;
            return HttpResponse.json(profile(7));
          }
          return HttpResponse.json(profile(8));
        }),
      );
      const { fake } = renderLifecycle();
      await waitFor(() => expect(meCalls).toBe(1));
      fromOtherTab(fake, { type: 'login' });
      release();
      await waitFor(() => expect(stateText()).toBe('unauth:reauthRequired:2'));
      expect(meCalls).toBe(2);
    });

    it('언마운트하면 채널을 닫는다', async () => {
      server.use(http.get(ME, () => HttpResponse.json(profile())));
      const { fake, view } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      expect(fake.openCount()).toBe(1);
      view.unmount();
      expect(fake.openCount()).toBe(0);
    });
  });

  describe('재활성화 확인(FE-T048)', () => {
    function setVisibility(value: DocumentVisibilityState) {
      Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => value });
    }

    it('visible 재확인은 60초 간격이고, BFCache 복원은 간격과 관계없이 확인한다', async () => {
      const meCalls = { count: 0 };
      server.use(
        http.get(ME, () => {
          meCalls.count += 1;
          return HttpResponse.json(profile());
        }),
      );
      const now = vi.spyOn(Date, 'now');
      now.mockReturnValue(1_000_000);
      renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      expect(meCalls.count).toBe(1);

      setVisibility('visible');
      now.mockReturnValue(1_000_000 + VISIBILITY_RECHECK_MS - 1);
      act(() => document.dispatchEvent(new Event('visibilitychange')));
      await new Promise((r) => setTimeout(r, 20));
      expect(meCalls.count).toBe(1);

      now.mockReturnValue(1_000_000 + VISIBILITY_RECHECK_MS);
      act(() => document.dispatchEvent(new Event('visibilitychange')));
      await waitFor(() => expect(meCalls.count).toBe(2));

      act(() => window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
      await waitFor(() => expect(meCalls.count).toBe(3));
    });
  });

  describe('로그아웃(FE-T049)', () => {
    it('204면 signedOut, 로그아웃 알림, 결과 불명 표시 해제', async () => {
      localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
      server.use(http.get(ME, () => HttpResponse.json(profile())), http.post(LOGOUT, () => new HttpResponse(null, { status: 204 })));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      let outcome: unknown;
      await act(async () => {
        outcome = await latest?.logout();
      });
      expect(outcome).toBe('signedOut');
      expect(stateText()).toBe('unauth:signedOut:2');
      expect(fake.posted).toMatchObject([{ type: 'logout' }]);
      expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
    });

    it('503이면 인증 상태를 유지하고 failed', async () => {
      server.use(http.get(ME, () => HttpResponse.json(profile())), http.post(LOGOUT, () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE')));
      renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      let outcome: unknown;
      await act(async () => {
        outcome = await latest?.logout();
      });
      expect(outcome).toBe('failed');
      expect(stateText()).toBe('auth:7:USER:1');
    });

    it('진행 중이면 다시 실행하지 않는다(busy), 요청은 1건', async () => {
      let release!: () => void;
      const gate = new Promise<void>((r) => (release = r));
      const calls = { count: 0 };
      server.use(
        http.get(ME, () => HttpResponse.json(profile())),
        http.post(LOGOUT, async () => {
          calls.count += 1;
          await gate;
          return new HttpResponse(null, { status: 204 });
        }),
      );
      renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      let first!: Promise<unknown>;
      let second: unknown;
      await act(async () => {
        first = latest?.logout() ?? Promise.resolve();
        second = await latest?.logout();
      });
      expect(second).toBe('busy');
      release();
      await act(async () => {
        await first;
      });
      expect(calls.count).toBe(1);
    });
  });

  describe('모든 기기 로그아웃 성공 전환(FE-T074)', () => {
    it('같은 세대면 signedOutAll로 끝내고 로그아웃 알림·결과 불명 표시 해제, /auth/logout은 보내지 않는다(FE-D077)', async () => {
      localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
      const logoutCalls = { count: 0 };
      server.use(
        http.get(ME, () => HttpResponse.json(profile())),
        http.post(LOGOUT, () => {
          logoutCalls.count += 1;
          return new HttpResponse(null, { status: 204 });
        }),
      );
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      let ended: unknown;
      act(() => {
        ended = latest?.completeSignOutAll(1);
      });
      expect(ended).toBe(true);
      expect(stateText()).toBe('unauth:signedOutAll:2');
      expect(fake.posted).toMatchObject([{ type: 'logout' }]);
      expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
      expect(logoutCalls.count).toBe(0);
    });

    it('요청을 시작한 세대가 아니면 아무것도 바꾸지 않는다(이전 세대 응답 무시)', async () => {
      localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
      server.use(http.get(ME, () => HttpResponse.json(profile())));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      let ended: unknown;
      act(() => {
        ended = latest?.completeSignOutAll(0);
      });
      expect(ended).toBe(false);
      expect(stateText()).toBe('auth:7:USER:1');
      expect(fake.posted).toEqual([]);
      expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
    });

    // FE-T077·FE-D084: 탈퇴 성공도 같은 전환이고 이 탭 사유만 withdrawn이다(다른 탭은 logout 알림으로 signedOut).
    it('사유 withdrawn을 주면 withdrawn으로 끝내고 같은 알림·표시 해제를 한다', async () => {
      localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
      server.use(http.get(ME, () => HttpResponse.json(profile())));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('auth:7:USER:1'));
      let ended: unknown;
      act(() => {
        ended = latest?.completeSignOutAll(1, 'withdrawn');
      });
      expect(ended).toBe(true);
      expect(stateText()).toBe('unauth:withdrawn:2');
      expect(fake.posted).toMatchObject([{ type: 'logout' }]);
      expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
    });

    it('이미 미인증이면 false이고 알림을 보내지 않는다', async () => {
      server.use(http.get(ME, () => problem(401, 'AUTH_UNAUTHENTICATED')), http.post(REFRESH, () => problem(401, 'AUTH_REFRESH_INVALID')));
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toMatch(/^unauth:/));
      const before = fake.posted.length;
      let ended: unknown;
      act(() => {
        ended = latest?.completeSignOutAll(latest.state.epoch);
      });
      expect(ended).toBe(false);
      expect(fake.posted).toHaveLength(before);
    });
  });

  it('생명주기가 없는 어댑터에서 logout은 busy가 아니라 failed다', async () => {
    render(
      <AuthProvider adapter={unavailableAuthAdapter} client={createApiClient()}>
        <Probe />
      </AuthProvider>,
    );
    await waitFor(() => expect(stateText()).toBe('unauth:initial:0'));
    let outcome: unknown;
    await act(async () => {
      outcome = await latest?.logout();
    });
    expect(outcome).toBe('failed');
  });

  describe('로그인 성공(FE-T051)', () => {
    it('completeLogin은 두 표시를 지우고 로그인 알림을 보낸다', async () => {
      sessionStorage.setItem(REAUTH_KEY, '1');
      localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
      const { fake } = renderLifecycle();
      await waitFor(() => expect(stateText()).toBe('unauth:reauthRequired:0'));
      act(() => {
        expect(latest?.completeLogin({ memberId: 7, role: 'USER' })).toBe(true);
      });
      expect(stateText()).toBe('auth:7:USER:1');
      expect(sessionStorage.getItem(REAUTH_KEY)).toBeNull();
      expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
      expect(fake.posted).toMatchObject([{ type: 'login' }]);
    });
  });
});
