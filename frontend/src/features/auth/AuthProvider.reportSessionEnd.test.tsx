import { act, render, screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { useEffect } from 'react';
import { beforeEach, describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeLocks } from '../../test/fakeLocks';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createApiClient } from '../../shared/api/apiClient';
import { REAUTH_KEY, REFRESH_STATE_KEY } from './authMarkers';
import { AuthProvider } from './AuthProvider';
import type { AuthState } from './authState';
import { createMemberAuthAdapter } from './memberAuthAdapter';
import { useAuth } from './useAuth';

// FE-T060: 화면 요청(회원 프로필)이 알려 주는 세션 종료 진입점(FE-D057 (3), ④ 보완 1).

const ME = '*/api/v1/members/me';
const LOGOUT = '*/api/v1/auth/logout';
const profile = (memberId = 7) => ({ memberId, accountType: 'LOCAL', username: 'u', email: 'e@x.io', emailVerified: true, nickname: 'n', role: 'USER', accountStatus: 'ACTIVE' });

let latest: ReturnType<typeof useAuth> | null = null;
function Probe() {
  const auth = useAuth();
  useEffect(() => {
    latest = auth;
  });
  const s = auth.state as AuthState<{ memberId: number }>;
  return <p data-testid="state">{s.status === 'authenticated' ? `auth:${s.epoch}` : s.status === 'unauthenticated' ? `unauth:${s.reason}:${s.epoch}` : 'init'}</p>;
}
const stateText = () => screen.getByTestId('state').textContent;

async function renderAuthenticated() {
  let logoutCalls = 0;
  server.use(
    http.get(ME, () => HttpResponse.json(profile())),
    http.post(LOGOUT, () => {
      logoutCalls += 1;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  const fake = createFakeBroadcastChannelClass();
  const client = createApiClient();
  const adapter = createMemberAuthAdapter({ client, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  render(
    <AuthProvider adapter={adapter} client={client}>
      <Probe />
    </AuthProvider>,
  );
  await waitFor(() => expect(stateText()).toBe('auth:1'));
  return { fake, logoutCalls: () => logoutCalls };
}

const auth = () => {
  if (latest === null) throw new Error('Probe가 아직 렌더되지 않았다');
  return latest;
};

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  latest = null;
});

describe('reportSessionEnd(FE-T060)', () => {
  it('accountDisabled(세션 종료 확정)는 결과 불명 표시를 지운다(FE-D048 (5))', async () => {
    await renderAuthenticated();
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    act(() => {
      auth().reportSessionEnd(1, 'accountDisabled');
    });
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
  });

  it('이전 세대의 accountDisabled 보고는 결과 불명 표시를 지우지 않는다', async () => {
    await renderAuthenticated();
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    act(() => {
      auth().reportSessionEnd(0, 'accountDisabled');
    });
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
  });

  it('reauthRequired는 결과 불명 표시를 지우지 않는다', async () => {
    await renderAuthenticated();
    localStorage.setItem(REFRESH_STATE_KEY, 'unknown');
    act(() => {
      auth().reportSessionEnd(1, 'reauthRequired');
    });
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
  });

  it('현재 세대의 accountDisabled는 확정 세션 상실로 끝내고 다른 탭에 세션 상실 알림을 보낸다', async () => {
    const { fake, logoutCalls } = await renderAuthenticated();
    let ended = false;
    act(() => {
      ended = auth().reportSessionEnd(1, 'accountDisabled');
    });
    expect(ended).toBe(true);
    expect(stateText()).toBe('unauth:accountDisabled:2');
    expect(fake.posted).toMatchObject([{ type: 'session-lost', reason: 'accountDisabled' }]);
    expect(sessionStorage.getItem(REAUTH_KEY)).toBeNull();
    expect(logoutCalls()).toBe(0);
  });

  it('현재 세대의 reauthRequired는 재인증 표시를 남기고 세션 상실 알림을 보내지 않는다', async () => {
    const { fake, logoutCalls } = await renderAuthenticated();
    let ended = false;
    act(() => {
      ended = auth().reportSessionEnd(1, 'reauthRequired');
    });
    expect(ended).toBe(true);
    expect(stateText()).toBe('unauth:reauthRequired:2');
    expect(sessionStorage.getItem(REAUTH_KEY)).not.toBeNull();
    expect(fake.posted).toEqual([]);
    expect(logoutCalls()).toBe(0);
  });

  it('이전 세대의 보고는 현재 세션을 끝내지 않는다(표시·알림 없음)', async () => {
    const { fake } = await renderAuthenticated();
    let disabled = true;
    let reauth = true;
    act(() => {
      disabled = auth().reportSessionEnd(0, 'accountDisabled');
      reauth = auth().reportSessionEnd(0, 'reauthRequired');
    });
    expect(disabled).toBe(false);
    expect(reauth).toBe(false);
    expect(stateText()).toBe('auth:1');
    expect(sessionStorage.getItem(REAUTH_KEY)).toBeNull();
    expect(fake.posted).toEqual([]);
  });

  it('이미 끝난 세션에 다시 보고해도 두 번 전이하거나 알림을 다시 보내지 않는다', async () => {
    const { fake } = await renderAuthenticated();
    act(() => {
      auth().reportSessionEnd(1, 'accountDisabled');
    });
    let again = true;
    act(() => {
      again = auth().reportSessionEnd(2, 'reauthRequired');
    });
    expect(again).toBe(false);
    expect(stateText()).toBe('unauth:accountDisabled:2');
    expect(sessionStorage.getItem(REAUTH_KEY)).toBeNull();
    expect(fake.posted).toHaveLength(1);
  });
});
