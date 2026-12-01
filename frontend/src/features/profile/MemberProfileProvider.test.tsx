import { act, render, screen, waitFor } from '@testing-library/react';
import { delay, http, HttpResponse } from 'msw';
import { StrictMode, useEffect, type ReactNode } from 'react';
import { beforeEach, describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeLocks } from '../../test/fakeLocks';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createApiClient } from '../../shared/api/apiClient';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { AUTH_CHANNEL_NAME } from '../auth/authChannel';
import { REAUTH_KEY } from '../auth/authMarkers';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import { AuthProvider } from '../auth/AuthProvider';
import type { AuthState } from '../auth/authState';
import { createMemberAuthAdapter } from '../auth/memberAuthAdapter';
import { useAuth } from '../auth/useAuth';
import { MemberProfileProvider } from './MemberProfileProvider';
import { useMemberProfile } from './useMemberProfile';

// FE-T054(공유 프로필)·FE-T058(조회 실패)·FE-T059(세대·주체 검사)·FE-T060(세션 종료 보고).

const ME = '*/api/v1/members/me';
const REFRESH = '*/api/v1/auth/refresh';
const ITEMS = '*/api/v1/items';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const problem = (status: number, code: string) => HttpResponse.json({ status, code }, { status, headers: PROBLEM });
const body = (nickname: string, memberId = 7, role = 'USER') => ({
  memberId,
  accountType: 'LOCAL',
  username: 'tester01',
  email: 'tester@example.com',
  emailVerified: true,
  nickname,
  role,
  accountStatus: 'ACTIVE',
});

type Principal = { memberId: number; role: string };
let latestAuth: ReturnType<typeof useAuth> | null = null;
let latestProfile: ReturnType<typeof useMemberProfile> | null = null;
/** 렌더마다 (인증 세대, 보인 닉네임)을 남긴다. 이전 주체의 프로필이 한 번이라도 그려졌는지 본다. */
let renders: string[] = [];

function Probe({ label }: { label: string }) {
  const auth = useAuth();
  const profile = useMemberProfile();
  useEffect(() => {
    latestAuth = auth;
    latestProfile = profile;
  });
  const s = auth.state as AuthState<Principal>;
  const authText = s.status === 'authenticated' ? `auth:${s.epoch}:${s.principal.role}` : s.status === 'unauthenticated' ? `unauth:${s.reason}` : 'init';
  renders.push(`${authText}|${profile.profile?.nickname ?? '-'}`);
  return (
    <p data-testid={label}>
      {authText}|{profile.status}|{profile.profile?.nickname ?? '-'}
    </p>
  );
}
const text = (label = 'a') => screen.getByTestId(label).textContent;

/**
 * `/me` 응답을 순서대로 준다. 첫 응답은 인증 초기화가 쓴다. 다음 응답부터 프로필 조회(또는 인증 확인)가 쓴다.
 */
function meSequence(...responses: (() => Response | Promise<Response>)[]) {
  const calls = { count: 0 };
  server.use(
    http.get(ME, () => {
      const next = responses[Math.min(calls.count, responses.length - 1)];
      calls.count += 1;
      return next!();
    }),
  );
  return calls;
}

function renderProfile(options: { consumers?: number } = {}) {
  const fake = createFakeBroadcastChannelClass();
  const client = createApiClient();
  const adapter = createMemberAuthAdapter({ client, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const consumers = Array.from({ length: options.consumers ?? 1 }, (_, i) => <Probe key={i} label={String.fromCharCode(97 + i)} />);
  const tree: ReactNode = (
    <AuthProvider adapter={adapter} client={client}>
      <MemberProfileProvider client={client}>{consumers}</MemberProfileProvider>
    </AuthProvider>
  );
  const view = render(tree);
  return { fake, client, view };
}

function fromOtherTab(fake: ReturnType<typeof createFakeBroadcastChannelClass>, message: Record<string, unknown>) {
  act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { ...message, id: crypto.randomUUID(), sender: 'other-tab' }));
}

/** 응답을 붙잡아 두었다가 open()으로 보낸다(시간 지연에 기대지 않는다). */
function hold() {
  let open = () => undefined as void;
  const wait = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { wait, open: () => open() };
}

const auth = () => latestAuth!;
const profileCtx = () => latestProfile!;

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  document.cookie = 'XSRF-TOKEN=t1; path=/';
  latestAuth = null;
  latestProfile = null;
  renders = [];
});

describe('공유 회원 프로필(FE-T054)', () => {
  it('인증되면 session 범위 GET을 한 번 보내고 여러 소비자가 같은 프로필을 쓴다', async () => {
    const calls = meSequence(
      () => HttpResponse.json(body('init')),
      () => HttpResponse.json(body('테스터')),
    );
    renderProfile({ consumers: 2 });
    await waitFor(() => expect(text('a')).toBe('auth:1:USER|ready|테스터'));
    expect(text('b')).toBe('auth:1:USER|ready|테스터');
    expect(calls.count).toBe(2); // 초기화 1 + 프로필 1
  });

  it('프로필을 브라우저 저장소에 저장하지 않는다', async () => {
    meSequence(
      () => HttpResponse.json(body('init')),
      () => HttpResponse.json(body('테스터')),
    );
    renderProfile();
    await waitFor(() => expect(text()).toContain('|ready|'));
    for (const storage of [localStorage, sessionStorage]) {
      for (let i = 0; i < storage.length; i += 1) {
        const value = storage.getItem(storage.key(i)!) ?? '';
        expect(value).not.toContain('tester@example.com');
        expect(value).not.toContain('테스터');
      }
    }
  });

  it('StrictMode의 Effect 재실행에서도 마지막 요청의 응답만 반영한다', async () => {
    // 인증 초기화의 `/me`와 섞이지 않게 고정된 인증 상태(세대 1, 회원 7)로 렌더한다. 여기서 `/me`는 모두 프로필 조회다.
    // 가상 언마운트로 취소된 요청은 서버에 닿지 않을 수도 있다. 서버에 닿은 요청마다 다른 닉네임을 주고, 마지막 요청의 값만 보이는지 본다.
    let profileCalls = 0;
    server.use(
      http.get(ME, async () => {
        profileCalls += 1;
        const nickname = `요청${profileCalls}`;
        if (profileCalls === 1) await delay(50);
        return HttpResponse.json(body(nickname));
      }),
    );
    const client = createApiClient();
    client.attachAuthBridge(createFakeAuthBridge().bridge);
    const fixed: AuthContextValue = {
      state: { status: 'authenticated', epoch: 1, principal: { memberId: 7, role: 'USER' } },
      retry: () => undefined,
      completeLogin: () => false,
      logout: async () => 'busy',
      completeSignOutAll: () => false,
      reportSessionEnd: () => false,
    };
    render(
      <StrictMode>
        <AuthContext value={fixed}>
          <MemberProfileProvider client={client}>
            <Probe label="a" />
          </MemberProfileProvider>
        </AuthContext>
      </StrictMode>,
    );
    await waitFor(() => expect(text()).toContain('|ready|'));
    await act(() => delay(80));
    const last = `요청${profileCalls}`;
    expect(profileCalls).toBeLessThanOrEqual(2);
    expect(text()).toBe(`auth:1:USER|ready|${last}`);
    expect(renders.filter((r) => !r.endsWith('|-')).every((r) => r.endsWith(`|${last}`))).toBe(true);
  });

  it('레이아웃이 언마운트되면 진행 중인 조회를 취소한다', async () => {
    let aborted = false;
    let profileCalls = 0;
    server.use(
      http.get(ME, async ({ request }) => {
        profileCalls += 1;
        if (profileCalls === 1) return HttpResponse.json(body('init'));
        await new Promise<void>((resolve) => request.signal.addEventListener('abort', () => resolve(), { once: true }));
        aborted = true;
        return HttpResponse.json(body('늦은'));
      }),
    );
    const { view } = renderProfile();
    await waitFor(() => expect(profileCalls).toBe(2));
    view.unmount();
    await waitFor(() => expect(aborted).toBe(true));
  });
});

describe('조회 실패(FE-T058)', () => {
  it('실패하면 error가 되고 자동으로 다시 조회하지 않는다', async () => {
    const calls = meSequence(
      () => HttpResponse.json(body('init')),
      () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE'),
      () => HttpResponse.json(body('테스터')),
    );
    renderProfile({ consumers: 2 });
    await waitFor(() => expect(text()).toBe('auth:1:USER|error|-'));
    await act(() => delay(30));
    expect(calls.count).toBe(2);
  });

  it('사용자 재시도는 한 번만 보낸다(연속 호출 중복 방지)', async () => {
    const calls = meSequence(
      () => HttpResponse.json(body('init')),
      () => HttpResponse.json(null, { status: 500 }),
      async () => {
        await delay(20);
        return HttpResponse.json(body('테스터'));
      },
    );
    renderProfile();
    await waitFor(() => expect(text()).toBe('auth:1:USER|error|-'));
    act(() => {
      profileCtx().retry();
      profileCtx().retry();
    });
    await waitFor(() => expect(text()).toBe('auth:1:USER|ready|테스터'));
    expect(calls.count).toBe(3);
  });
});

describe('세대·주체 검사(FE-T059)', () => {
  it('세대가 바뀌면 이전 프로필을 한 번도 그리지 않고 새 세대에서 다시 조회한다', async () => {
    meSequence(
      () => HttpResponse.json(body('init')),
      () => HttpResponse.json(body('이전')),
      () => HttpResponse.json(body('새로운')),
    );
    renderProfile();
    await waitFor(() => expect(text()).toBe('auth:1:USER|ready|이전'));
    renders = [];
    act(() => {
      auth().completeLogin({ memberId: 7, role: 'USER' });
    });
    await waitFor(() => expect(text()).toBe('auth:2:USER|ready|새로운'));
    expect(renders.some((r) => r.startsWith('auth:2') && r.endsWith('|이전'))).toBe(false);
  });

  it('세션이 끝나면 프로필을 그리지 않는다', async () => {
    meSequence(
      () => HttpResponse.json(body('init')),
      () => HttpResponse.json(body('이전')),
    );
    const { fake } = renderProfile();
    await waitFor(() => expect(text()).toBe('auth:1:USER|ready|이전'));
    renders = [];
    fromOtherTab(fake, { type: 'logout' });
    expect(text()).toBe('unauth:signedOut|loading|-');
    expect(renders.some((r) => r.startsWith('unauth') && !r.endsWith('|-'))).toBe(false);
  });

  it('조회 중에 세대가 바뀌면 이전 세대 GET 응답을 버린다', async () => {
    const held = hold();
    let profileCalls = 0;
    server.use(
      http.get(ME, async () => {
        profileCalls += 1;
        if (profileCalls === 1) return HttpResponse.json(body('init'));
        if (profileCalls === 2) {
          await held.wait;
          return HttpResponse.json(body('이전'));
        }
        return HttpResponse.json(body('새로운'));
      }),
    );
    renderProfile();
    await waitFor(() => expect(profileCalls).toBe(2));
    act(() => {
      auth().completeLogin({ memberId: 7, role: 'USER' });
    });
    await waitFor(() => expect(text()).toBe('auth:2:USER|ready|새로운'));
    held.open();
    await act(() => delay(30));
    expect(text()).toBe('auth:2:USER|ready|새로운');
    expect(renders.some((r) => r.endsWith('|이전'))).toBe(false);
  });

  it('현재 세대 응답의 memberId가 다르면 재인증 필요로 끝내고 세션 상실 알림을 보내지 않는다', async () => {
    meSequence(
      () => HttpResponse.json(body('init', 7)),
      () => HttpResponse.json(body('다른회원', 8)),
    );
    const { fake } = renderProfile();
    await waitFor(() => expect(text()).toBe('unauth:reauthRequired|loading|-'));
    expect(sessionStorage.getItem(REAUTH_KEY)).not.toBeNull();
    expect(fake.posted).toEqual([]);
    expect(renders.some((r) => r.endsWith('|다른회원'))).toBe(false);
  });

  it('현재 세대 GET이 403 MEMBER_ACCOUNT_DISABLED면 계정 사용 중지로 끝내고 세션 상실을 알린다', async () => {
    meSequence(
      () => HttpResponse.json(body('init')),
      () => problem(403, 'MEMBER_ACCOUNT_DISABLED'),
    );
    const { fake } = renderProfile();
    await waitFor(() => expect(text()).toBe('unauth:accountDisabled|loading|-'));
    expect(fake.posted).toMatchObject([{ type: 'session-lost', reason: 'accountDisabled' }]);
  });

  it('이전 세대에 보낸 GET의 403은 현재 세션을 끝내지 않는다', async () => {
    const held = hold();
    let profileCalls = 0;
    server.use(
      http.get(ME, async () => {
        profileCalls += 1;
        if (profileCalls === 1) return HttpResponse.json(body('init'));
        if (profileCalls === 2) {
          await held.wait;
          return problem(403, 'MEMBER_ACCOUNT_DISABLED');
        }
        return HttpResponse.json(body('새로운'));
      }),
    );
    const { fake } = renderProfile();
    await waitFor(() => expect(profileCalls).toBe(2));
    act(() => {
      auth().completeLogin({ memberId: 7, role: 'USER' });
    });
    await waitFor(() => expect(text()).toBe('auth:2:USER|ready|새로운'));
    held.open();
    await act(() => delay(30));
    expect(text()).toBe('auth:2:USER|ready|새로운');
    expect(fake.posted).toMatchObject([{ type: 'login' }]);
  });

  it('같은 회원의 role 변경(세대 유지)에서는 프로필을 유지하고 다시 조회하지 않는다', async () => {
    const calls = meSequence(
      () => HttpResponse.json(body('init')),
      () => HttpResponse.json(body('테스터')),
      () => HttpResponse.json(body('확인용', 7, 'ADMIN')),
    );
    const { fake } = renderProfile();
    await waitFor(() => expect(text()).toBe('auth:1:USER|ready|테스터'));
    fromOtherTab(fake, { type: 'login' }); // 인증 탭은 `/me`로 주체를 맞춘다(FE-D051), role만 다르면 세대 유지(FE-D050)
    await waitFor(() => expect(text()).toBe('auth:1:ADMIN|ready|테스터'));
    await act(() => delay(30));
    expect(calls.count).toBe(3);
  });

  it('정상 Refresh(세대 유지) 뒤에도 프로필을 유지한다', async () => {
    let items = 0;
    meSequence(
      () => HttpResponse.json(body('init')),
      () => HttpResponse.json(body('테스터')),
      () => problem(401, 'AUTH_UNAUTHENTICATED'),
      () => HttpResponse.json(body('확인용')),
    );
    server.use(
      http.post(REFRESH, () => HttpResponse.json({ memberId: 7, role: 'USER', accessTokenExpiresAt: '2026-11-29T10:15:00Z' })),
      http.get(ITEMS, () => (items++ === 0 ? problem(401, 'AUTH_UNAUTHENTICATED') : HttpResponse.json({ ok: true }))),
    );
    const { client } = renderProfile();
    await waitFor(() => expect(text()).toBe('auth:1:USER|ready|테스터'));
    await act(() => client.request({ method: 'get', path: '/v1/items', authScope: 'session' }));
    expect(text()).toBe('auth:1:USER|ready|테스터');
  });
});
