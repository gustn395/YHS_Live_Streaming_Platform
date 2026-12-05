import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it } from 'vitest';
import { server } from '../../test/msw/server';
import { createFakeLocks } from '../../test/fakeLocks';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { AUTH_CHANNEL_NAME } from '../../features/auth/authChannel';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { PROFILE_TEXT } from '../../features/profile/profileText';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';
import { LAYOUT_TEXT } from './layoutText';

// FE-T053(라우팅·레이아웃)·FE-T055(계정 유형별 표시)·FE-T058(조회 실패 화면)·FE-T059(저장 중 세대 변경).

const ME = '*/api/v1/members/me';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const local = (nickname = '테스터') => ({
  memberId: 7,
  accountType: 'LOCAL',
  username: 'tester01',
  email: 'tester@example.com',
  emailVerified: true,
  nickname,
  role: 'USER',
  accountStatus: 'ACTIVE',
});
const google = () => ({ ...local('구글사용자'), accountType: 'GOOGLE', username: null, email: 'g@example.com' });

function hold() {
  let open = () => undefined as void;
  const wait = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { wait, open: () => open() };
}

/** `/me` 응답을 순서대로 준다(첫 응답은 인증 초기화). 마지막 응답을 계속 쓴다. */
function meSequence(...responses: (() => Response | Promise<Response>)[]) {
  const calls = { count: 0 };
  server.use(
    http.get(ME, () => {
      const next = responses[Math.min(calls.count, responses.length - 1)]!;
      calls.count += 1;
      return next();
    }),
  );
  return calls;
}

function renderApp(path: string) {
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(<AppProviders router={router} adapter={adapter} client={apiClient} />);
  return { router, fake, user: userEvent.setup() };
}

function fromOtherTab(fake: ReturnType<typeof createFakeBroadcastChannelClass>, message: Record<string, unknown>) {
  act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { ...message, id: crypto.randomUUID(), sender: 'other-tab' }));
}

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  document.cookie = 'XSRF-TOKEN=t1; path=/';
  // 미인증 경로: `/me` 401 뒤 Refresh도 401이면 미인증이다(FE-D045).
  server.use(http.post('*/api/v1/auth/refresh', () => HttpResponse.json({ status: 401, code: 'AUTH_REFRESH_INVALID' }, { status: 401, headers: PROBLEM })));
});

describe('앱 레이아웃과 화면 경로(FE-T053)', () => {
  it('인증 화면 Header에 서비스 이름·내 정보·닉네임·로그아웃 하나가 있고 /app은 환영 문구와 내 정보 링크를 보인다', async () => {
    meSequence(() => HttpResponse.json(local()));
    renderApp('/app');
    const header = await screen.findByRole('banner');
    expect(within(header).getByRole('link', { name: LAYOUT_TEXT.serviceName })).toHaveAttribute('href', '/app');
    expect(within(header).getByRole('link', { name: LAYOUT_TEXT.myInfo })).toHaveAttribute('href', '/app/me');
    expect(await within(header).findByText('테스터')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: '로그아웃' })).toHaveLength(1);
    expect(within(header).getByRole('button', { name: '로그아웃' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: '내 화면' })).toBeInTheDocument();
    expect(screen.getByText(LAYOUT_TEXT.welcome)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: LAYOUT_TEXT.myInfoLink })).toHaveAttribute('href', '/app/me');
  });

  it('Header의 내 정보 링크로 /app/me에 간다', async () => {
    meSequence(() => HttpResponse.json(local()));
    const { router, user } = renderApp('/app');
    const header = await screen.findByRole('banner');
    await user.click(within(header).getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/me'));
    expect(await screen.findByRole('heading', { name: PROFILE_TEXT.title })).toBeInTheDocument();
  });

  it('공개 화면에는 앱 Header가 없다', async () => {
    meSequence(() => problem401());
    renderApp('/login');
    expect(await screen.findByRole('heading', { name: '로그인' })).toBeInTheDocument();
    expect(screen.queryByRole('banner')).toBeNull();
  });

  it('/app/me는 미인증이면 로그인 화면으로 간다', async () => {
    meSequence(() => problem401());
    const { router } = renderApp('/app/me');
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(new URLSearchParams(router.state.location.search).get('from')).toBe('/app/me');
  });
});

function problem401() {
  return HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: PROBLEM });
}

describe('계정 유형별 표시(FE-T055)', () => {
  it('LOCAL은 닉네임·이메일·로그인 방식·아이디를 보이고 내부 값은 보이지 않는다', async () => {
    meSequence(() => HttpResponse.json(local()));
    renderApp('/app/me');
    const main = await screen.findByRole('main');
    expect(await within(main).findByText('tester@example.com')).toBeInTheDocument();
    expect(within(main).getByText(PROFILE_TEXT.accountType.LOCAL)).toBeInTheDocument();
    expect(within(main).getByText(PROFILE_TEXT.username)).toBeInTheDocument();
    expect(within(main).getByText('tester01')).toBeInTheDocument();
    expect(within(main).getByText('테스터')).toBeInTheDocument();
    for (const hidden of ['USER', 'ACTIVE', 'true']) expect(within(main).queryByText(hidden)).toBeNull();
    expect(within(main).queryByText(/^7$/)).toBeNull();
  });

  it('GOOGLE은 로그인 방식을 Google 계정으로 보이고 아이디 행이 없다', async () => {
    meSequence(() => HttpResponse.json(google()));
    renderApp('/app/me');
    const main = await screen.findByRole('main');
    expect(await within(main).findByText(PROFILE_TEXT.accountType.GOOGLE)).toBeInTheDocument();
    expect(within(main).getByText('g@example.com')).toBeInTheDocument();
    expect(within(main).queryByText(PROFILE_TEXT.username)).toBeNull();
  });
});

describe('조회 실패 화면(FE-T058)', () => {
  it('실패하면 화면에 안내와 다시 시도를 보이고, Header는 닉네임 없이 링크와 로그아웃을 유지한다', async () => {
    meSequence(
      () => HttpResponse.json(local()),
      () => HttpResponse.json({ status: 503, code: 'AUTH_SESSION_STORE_UNAVAILABLE' }, { status: 503, headers: PROBLEM }),
      () => HttpResponse.json(local('다시받음')),
    );
    const { user } = renderApp('/app/me');
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(PROFILE_TEXT.loadFailed);
    const header = screen.getByRole('banner');
    expect(within(header).getByRole('link', { name: LAYOUT_TEXT.myInfo })).toBeInTheDocument();
    expect(within(header).getByRole('button', { name: '로그아웃' })).toBeInTheDocument();
    expect(within(header).queryByText('테스터')).toBeNull();
    await user.click(within(alert).getByRole('button', { name: PROFILE_TEXT.retry }));
    expect(await within(screen.getByRole('main')).findByText('다시받음')).toBeInTheDocument();
  });
});

describe('저장 중 세대 변경(FE-T059)', () => {
  it('저장 중 로그아웃되면 늦은 PATCH 응답과 수정 입력값을 버리고, 다시 들어오면 보기 화면이다', async () => {
    const calls = meSequence(
      () => HttpResponse.json(local()),
      () => HttpResponse.json(local()),
      () => HttpResponse.json(local('서버값')),
    );
    const held = hold();
    server.use(
      http.patch(ME, async () => {
        await held.wait;
        return HttpResponse.json(local('늦은응답'));
      }),
    );
    const { router, fake, user } = renderApp('/app/me');
    await user.click(await screen.findByRole('button', { name: PROFILE_TEXT.edit }));
    const input = screen.getByRole('textbox', { name: PROFILE_TEXT.nickname });
    await user.clear(input);
    await user.type(input, '입력중');
    await user.click(screen.getByRole('button', { name: PROFILE_TEXT.save }));
    fromOtherTab(fake, { type: 'logout' });
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    held.open();
    // 다른 탭 로그인 알림: 미인증 탭은 `/me`(세 번째 응답)로 확인해 다시 인증된다(FE-D051 (1)).
    fromOtherTab(fake, { type: 'login' });
    await waitFor(() => expect(calls.count).toBe(3));
    await act(() => new Promise((resolve) => setTimeout(resolve, 0)));
    await act(async () => {
      await router.navigate('/app/me');
    });
    const main = await screen.findByRole('main');
    expect(await within(main).findByText('서버값')).toBeInTheDocument();
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(screen.queryByText('늦은응답')).toBeNull();
    expect(screen.queryByText('입력중')).toBeNull();
  });
});

describe('방송 관리 링크(FE-T086)', () => {
  it('Header의 방송 관리는 /manage/broadcasts로 가는 일반 링크라 router 이동 없이 문서를 이동한다(FE-D099)', async () => {
    meSequence(() => HttpResponse.json(local()));
    const { router, user } = renderApp('/app');
    const header = await screen.findByRole('banner');
    const link = within(header).getByRole('link', { name: LAYOUT_TEXT.manageBroadcasts });
    expect(link).toHaveAttribute('href', '/manage/broadcasts');
    expect(within(header).getByRole('link', { name: LAYOUT_TEXT.myInfo })).toHaveAttribute('href', '/app/me');

    // router Link는 클릭 기본 동작을 막는다. 일반 링크는 막지 않는다. jsdom 문서 이동은 마지막에 여기서 막는다.
    let preventedByApp: boolean | null = null;
    const record = (event: MouseEvent) => {
      preventedByApp = event.defaultPrevented;
      event.preventDefault();
    };
    document.addEventListener('click', record);
    try {
      await user.click(link);
    } finally {
      document.removeEventListener('click', record);
    }
    expect(preventedByApp).toBe(false);
    expect(router.state.location.pathname).toBe('/app');
  });
});
