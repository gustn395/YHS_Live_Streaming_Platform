import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { StrictMode } from 'react';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { AUTH_CHANNEL_NAME } from '../../features/auth/authChannel';
import { DONATION_CHANNEL_NAME } from '../../features/donation/donationSignal';
import { DONATION_TEXT as T } from '../../features/donation/donationText';
import { ORDER_MARKS_KEY } from '../../features/donation/orderMarkStore';
import { orderMarkState } from '../../features/donation/paymentReturn';
import { OTP_TEXT } from '../../features/otp/otpText';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { resetToss, toss } from '../../test/fakeTossSdk';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T116: 결제 성공 Redirect의 승인 결과 화면(FE-D215~FE-D222). 실제 라우터·인증·공통 Client로 띄우고 Toss SDK만 대역이다.
vi.mock('@tosspayments/tosspayments-sdk', async () => (await import('../../test/fakeTossSdk')).tossSdkModule);
const config = vi.hoisted(() => ({ TOSS_CLIENT_KEY: 'test_gck_fake' as string | null }));
vi.mock('../../features/donation/donationConfig', () => config);

const ORDER_ID = '7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f';
const OTHER_ID = '0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b';
const SECRET = 'pk_secret_value';
const PATH = `/app/donations/${ORDER_ID}/success`;
const SUCCESS = `${PATH}?paymentType=NORMAL&orderId=${ORDER_ID}&paymentKey=${SECRET}&amount=5000`;
const GET = `GET /api/v1/donations/orders/${ORDER_ID}`;
const CONFIRM = `POST /api/v1/donations/orders/${ORDER_ID}/confirm`;
const CANCEL = `POST /api/v1/donations/orders/${ORDER_ID}/cancel`;
const CREATE = 'POST /api/v1/donations/orders';
const ACCEPTED = { accepted: true, mismatch: false };
const MISMATCHED = { accepted: false, mismatch: true };

const problem = (status: number, code: string) =>
  HttpResponse.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json' } });
let seen: string[];
let confirmBodies: unknown[];
let memberId: number;
/** 서버의 주문 상태. */
let status: string;
let respondGet: () => Response | Promise<Response>;
let respondConfirm: () => Response | Promise<Response>;
let respondCancel: () => Response | Promise<Response>;
const orderJson = (http = 200) =>
  HttpResponse.json(
    { orderId: ORDER_ID, broadcastId: 5, amount: 5000, message: '<b>응원</b>', status, expiresAt: '2026-12-25T01:30:00Z', createdAt: '2026-12-25T01:00:00Z' },
    { status: http },
  );
const confirmedAs = (next: string, http: number) => () => {
  status = next;
  return orderJson(http);
};
const count = (line: string) => seen.filter((s) => s === line).length;
const consoleLines: unknown[][] = [];

beforeEach(() => {
  resetToss();
  localStorage.clear();
  sessionStorage.clear();
  config.TOSS_CLIENT_KEY = 'test_gck_fake';
  document.cookie = 'XSRF-TOKEN=t; path=/';
  seen = [];
  confirmBodies = [];
  memberId = 7;
  status = 'PENDING';
  respondGet = () => orderJson();
  respondConfirm = confirmedAs('COMPLETED', 200);
  respondCancel = confirmedAs('CANCELED', 200);
  consoleLines.length = 0;
  for (const method of ['log', 'info', 'warn', 'error', 'debug'] as const) {
    vi.spyOn(console, method).mockImplementation((...args: unknown[]) => void consoleLines.push(args));
  }
  server.use(
    http.all('*/api/*', ({ request }) => {
      seen.push(`${request.method} ${new URL(request.url).pathname}`);
    }),
    http.get('*/api/v1/members/me', () =>
      HttpResponse.json({ memberId, accountType: 'LOCAL', username: 'u', email: 'u@example.com', emailVerified: true, nickname: '회원', role: 'USER', accountStatus: 'ACTIVE' }),
    ),
    http.get('*/api/v1/broadcasts/:id', () =>
      HttpResponse.json({
        id: 5,
        ownerId: 100,
        ownerNickname: '방송자',
        title: '방송 제목',
        description: null,
        status: 'LIVE',
        startedAt: '2026-12-25T00:00:00Z',
        interruptedAt: null,
        reconnectDeadlineAt: null,
        endedAt: null,
        createdAt: '2026-12-25T00:00:00Z',
      }),
    ),
    http.get('*/api/v1/donations/orders/:orderId', () => respondGet()),
    http.post('*/api/v1/donations/orders/:orderId/confirm', async ({ request }) => {
      confirmBodies.push(await request.json());
      return respondConfirm();
    }),
    http.post('*/api/v1/donations/orders/:orderId/cancel', () => respondCancel()),
  );
});
afterEach(() => vi.restoreAllMocks());

function open(entry: string | { pathname: string; state: unknown } = SUCCESS) {
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: [entry] });
  const view = render(
    <StrictMode>
      <AppProviders router={router} adapter={adapter} client={apiClient} />
    </StrictMode>,
  );
  return { router, fake, view, user: userEvent.setup() };
}
type App = ReturnType<typeof open>;
const button = (name: string) => screen.getByRole('button', { name });
const noButtons = () => expect(screen.queryAllByRole('button')).toEqual([]);
const stateOf = ({ router }: App) => router.state.location.state as unknown;
const storedMarks = () => sessionStorage.getItem(ORDER_MARKS_KEY);
const marksOf = () => {
  const { accepted, mismatch } = (JSON.parse(storedMarks() ?? '{}') as Record<string, typeof ACCEPTED>)[ORDER_ID] ?? { accepted: false, mismatch: false };
  return { accepted, mismatch };
};
/** 새로고침: 주소와 history.state만 남고 화면 메모리는 사라진다. */
const reload = (app: App) => {
  const { pathname, search, state } = app.router.state.location;
  expect(search).toBe('');
  app.view.unmount();
  return open({ pathname, state: state === null ? null : (JSON.parse(JSON.stringify(state)) as unknown) });
};
/** 탭을 숨겼다 다시 보여 다음 자동 조회를 바로 시작한다. */
const returnToTab = () => {
  const spy = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
  act(() => void document.dispatchEvent(new Event('visibilitychange')));
  spy.mockReturnValue('visible');
  act(() => void document.dispatchEvent(new Event('visibilitychange')));
};
const expectNoSecret = (app: App) => {
  const { location } = app.router.state;
  const places = JSON.stringify([location, { ...localStorage }, { ...sessionStorage }, consoleLines.map((line) => line.map(String))]);
  expect(places).not.toContain(SECRET);
  expect(document.body.innerHTML).not.toContain(SECRET);
};

describe('방송 화면에 보내는 완료 신호 (FE-D227)', () => {
  afterEach(() => vi.unstubAllGlobals());
  const openWindow = () => {
    const tabs = createFakeBroadcastChannelClass();
    vi.stubGlobal('BroadcastChannel', tabs.Channel);
    const names: string[] = [];
    const post = tabs.Channel.prototype.postMessage;
    vi.spyOn(tabs.Channel.prototype, 'postMessage').mockImplementation(function (this: BroadcastChannel, data: unknown) {
      names.push(this.name);
      post.call(this, data);
    });
    return { tabs, names };
  };

  it('완료면 방송 ID만 한 번 보낸다', async () => {
    const { tabs, names } = openWindow();
    open();
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(tabs.posted).toEqual([{ broadcastId: 5 }]);
    expect(names).toEqual([DONATION_CHANNEL_NAME]);
    expect(tabs.openCount()).toBe(0);
  });

  it('처리 중이면 보내지 않는다', async () => {
    const { tabs } = openWindow();
    respondConfirm = confirmedAs('APPROVING', 202);
    open();
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    expect(tabs.posted).toEqual([]);
  });

  const broken = (step: 'constructor' | 'postMessage' | 'close') =>
    class {
      constructor() {
        if (step === 'constructor') throw new Error('SecurityError');
      }
      postMessage() {
        if (step === 'postMessage') throw new Error('InvalidStateError');
      }
      close() {
        if (step === 'close') throw new Error('InvalidStateError');
      }
    };
  it.each([
    ['채널이 없어도', undefined],
    ['채널을 만들지 못해도', broken('constructor')],
    ['보내기에 실패해도', broken('postMessage')],
    ['닫기에 실패해도', broken('close')],
  ])('%s 완료 화면은 그대로이고 승인·조회를 더 하지 않는다', async (_name, Channel) => {
    vi.stubGlobal('BroadcastChannel', Channel);
    open();
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(screen.getByText(T.orderSummary(5000))).toBeInTheDocument();
    expect(screen.getByText(T.closeWindow)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
    noButtons();
    expect(count(CONFIRM)).toBe(1);
    expect(count(GET)).toBe(0);
  });
});

describe('승인', () => {
  it('한 번 승인하고 완료면 금액·메시지와 창을 닫아도 된다는 안내를 보인다. paymentKey는 어디에도 남지 않는다', async () => {
    const app = open();
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(screen.getByText(T.orderSummary(5000))).toBeInTheDocument();
    expect(screen.getByText('<b>응원</b>')).toBeInTheDocument();
    expect(screen.getByText(T.closeWindow)).toBeInTheDocument();
    noButtons();
    expect(screen.queryByRole('link')).toBeNull();
    expect(confirmBodies).toEqual([{ paymentKey: SECRET, amount: 5000 }]);
    expect(count(GET)).toBe(0);
    expect(app.router.state.location.pathname + app.router.state.location.search).toBe(PATH);
    expectNoSecret(app);
  });

  it('거절되면 조회한 상태를 보이고, 다시 후원하기는 이전 입력을 채운 후원 화면으로 간다', async () => {
    respondConfirm = () => {
      status = 'FAILED';
      return problem(409, 'DONATION_PAYMENT_REJECTED');
    };
    const { user, router } = open();
    expect(await screen.findByText(T.ended.FAILED)).toBeInTheDocument();
    await user.click(button(T.restart));
    expect(router.state.location.pathname).toBe('/app/broadcasts/5/donation');
    expect(await screen.findByLabelText(T.amountLabel)).toHaveValue('5000');
    expect(screen.getByLabelText(T.messageLabel)).toHaveValue('<b>응원</b>');
  });

  it('환불된 주문은 새 후원을 권하지 않는다', async () => {
    respondConfirm = () => {
      status = 'REFUNDED';
      return problem(409, 'DONATION_ORDER_NOT_CONFIRMABLE');
    };
    open();
    expect(await screen.findByText(T.refunded)).toBeInTheDocument();
    noButtons();
  });

  it('결과 불명 뒤 PENDING이면 누를 때만 같은 값으로 다시 승인하고, 연속으로 눌러도 한 번이다', async () => {
    respondConfirm = () => HttpResponse.error();
    const app = open();
    const again = await screen.findByRole('button', { name: T.confirmAgain });
    expect(screen.queryByRole('button', { name: T.resume })).toBeNull();
    expect(count(CONFIRM)).toBe(1);
    respondConfirm = confirmedAs('COMPLETED', 200);
    await app.user.dblClick(again);
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(confirmBodies).toEqual([
      { paymentKey: SECRET, amount: 5000 },
      { paymentKey: SECRET, amount: 5000 },
    ]);
    expectNoSecret(app);
  });
});

describe('인증', () => {
  const signOut = () =>
    server.use(
      http.get('*/api/v1/members/me', () => problem(401, 'AUTH_UNAUTHENTICATED')),
      http.post('*/api/v1/auth/refresh', () => problem(401, 'AUTH_REFRESH_INVALID')),
    );

  it('로그인이 필요하면 승인하지 않고, 복귀 주소에 paymentKey를 남기지 않는다', async () => {
    signOut();
    const app = open();
    await waitFor(() => expect(app.router.state.location.pathname).toBe('/login'));
    expect(app.router.state.location.search).toBe(`?${new URLSearchParams({ from: PATH }).toString()}`);
    expect(seen.filter((line) => line.includes('/donations'))).toEqual([]);
    expectNoSecret(app);
  });

  it('승인 중 로그인이 만료되면 공통 정책대로 로그인으로 보내고 주문을 조회하지 않는다', async () => {
    respondConfirm = () => {
      signOut();
      return problem(401, 'AUTH_UNAUTHENTICATED');
    };
    const app = open();
    await waitFor(() => expect(app.router.state.location.pathname).toBe('/login'));
    expect(count(CONFIRM)).toBe(1);
    expect(count(GET)).toBe(0);
    expectNoSecret(app);
  });

  it.each([
    ['로그아웃하면', 'logout', 7],
    ['다른 회원으로 로그인하면', 'login', 8],
  ])('승인 중 다른 탭에서 %s 늦은 응답을 무시하고 paymentKey를 버린다', async (_, type, nextMember) => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    respondConfirm = async () => {
      await gate;
      return confirmedAs('COMPLETED', 200)();
    };
    const app = open();
    await waitFor(() => expect(count(CONFIRM)).toBe(1));
    memberId = nextMember;
    act(() => app.fake.deliverRaw(AUTH_CHANNEL_NAME, { type, id: crypto.randomUUID(), sender: 'other-tab' }));
    await waitFor(() => expect(app.router.state.location.pathname).toBe('/login'));
    release();
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)));
    expect(screen.queryByText(T.completed)).toBeNull();
    expect(count(GET)).toBe(0);

    status = 'PENDING';
    await act(() => app.router.navigate(PATH));
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)));
    expect(count(CONFIRM)).toBe(1);
    expectNoSecret(app);
  });
});

describe('재로그인 (FE-D220)', () => {
  const MISMATCH = `${PATH}?orderId=${OTHER_ID}&paymentKey=${SECRET}&amount=5000`;
  const expire = () =>
    server.use(
      http.get('*/api/v1/members/me', () => problem(401, 'AUTH_UNAUTHENTICATED')),
      http.post('*/api/v1/auth/refresh', () => problem(401, 'AUTH_REFRESH_INVALID')),
    );
  /** Google 로그인: 외부로 나갔다가 Backend가 /login/otp로 보내 앱이 새로 로드된다. history.state는 없고 끝나면 /app이다(FE-D036). */
  const googleLogin = async (app: App, id = 7) => {
    app.view.unmount();
    const next = open('/login/otp');
    server.use(http.post('*/api/v1/auth/otp/verify', () => HttpResponse.json({ memberId: id, role: 'USER', accessTokenExpiresAt: '2099-01-01T00:15:00Z' })));
    await screen.findByRole('link', { name: OTP_TEXT.restartLink });
    const code = screen.getByLabelText('인증 번호', { selector: 'input' });
    await waitFor(() => expect(code).toBeEnabled());
    memberId = id;
    server.use(
      http.get('*/api/v1/members/me', () =>
        HttpResponse.json({ memberId, accountType: 'GOOGLE', username: null, email: 'u@example.com', emailVerified: true, nickname: '회원', role: 'USER', accountStatus: 'ACTIVE' }),
      ),
    );
    await next.user.type(code, '0420');
    await next.user.click(button('확인'));
    await waitFor(() => expect(next.router.state.location.pathname).toBe('/app'));
    return next;
  };
  /** 처리 중에 로그인이 만료돼 로그인 화면으로 간다. */
  const acceptedThenExpired = async () => {
    respondConfirm = confirmedAs('APPROVING', 202);
    const app = open();
    await screen.findByText(T.processing);
    respondGet = () => problem(401, 'AUTH_UNAUTHENTICATED');
    expire();
    returnToTab();
    await waitFor(() => expect(app.router.state.location.pathname).toBe('/login'));
    respondGet = () => orderJson();
    return app;
  };

  it('202를 받은 주문은 앱이 다시 로드돼도 처리 중을 유지하고, 최종 상태를 확인하면 표시를 지운다', async () => {
    const app = await googleLogin(await acceptedThenExpired());
    status = 'PENDING';
    await act(() => app.router.navigate(PATH));
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    noButtons();
    expect(count(CONFIRM)).toBe(1);
    expect(storedMarks()).toContain(ORDER_ID);
    expectNoSecret(app);

    status = 'COMPLETED';
    returnToTab();
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(storedMarks()).toBeNull();
  });

  it('로그인 전에 연 불일치 주소도 앱이 다시 로드된 뒤 결제·취소를 막는다. 최종 상태여도 표시를 지우지 않는다', async () => {
    expire();
    const first = open(MISMATCH);
    await waitFor(() => expect(first.router.state.location.pathname).toBe('/login'));
    const app = await googleLogin(first);
    await act(() => app.router.navigate(PATH));
    expect(await screen.findByText(T.stillPending)).toBeInTheDocument();
    expect(screen.getByText(T.mismatch)).toBeInTheDocument();
    noButtons();
    expect(count(CONFIRM)).toBe(0);
    expectNoSecret(app);

    app.view.unmount();
    status = 'EXPIRED';
    open(PATH);
    expect(await screen.findByText(T.ended.EXPIRED)).toBeInTheDocument();
    noButtons();
    expect(marksOf()).toEqual(MISMATCHED);
  });

  it('불일치 표시가 있는 탭에서는 같은 주문의 정상 성공 주소로 들어와도 승인하지 않는다', async () => {
    const first = open(MISMATCH);
    await screen.findByText(T.stillPending);
    first.view.unmount();
    const app = open(SUCCESS);
    expect(await screen.findByText(T.stillPending)).toBeInTheDocument();
    expect(screen.getByText(T.mismatch)).toBeInTheDocument();
    noButtons();
    expect(count(CONFIRM)).toBe(0);
    expectNoSecret(app);
  });

  it('표시는 그 주문에만 적용한다', async () => {
    const first = open(MISMATCH);
    await screen.findByText(T.stillPending);
    await act(() => first.router.navigate(`/app/donations/${OTHER_ID}/success`));
    respondGet = () => HttpResponse.json({ orderId: OTHER_ID, broadcastId: 5, amount: 5000, message: null, status: 'PENDING', expiresAt: '2026-12-25T01:30:00Z', createdAt: '2026-12-25T01:00:00Z' });
    expect(await screen.findByRole('button', { name: T.resume })).toBeInTheDocument();
  });

  it('다른 회원으로 로그인하면 결과 화면에 오지 않아도 이전 회원의 표시를 지운다', async () => {
    const first = await acceptedThenExpired();
    expect(storedMarks()).toContain(ORDER_ID);
    await googleLogin(first, 8);
    await waitFor(() => expect(storedMarks()).toBeNull());
  });

  it('저장소를 쓸 수 없으면 history.state로 새로고침 뒤에도 처리 중을 유지한다', async () => {
    for (const method of ['getItem', 'setItem', 'removeItem'] as const) {
      const original = Storage.prototype[method] as (this: Storage, ...args: string[]) => string | null;
      vi.spyOn(Storage.prototype, method).mockImplementation(function (this: Storage, ...args: string[]) {
        if (args[0] === ORDER_MARKS_KEY) throw new DOMException('denied', 'SecurityError');
        return original.apply(this, args);
      } as never);
    }
    respondConfirm = confirmedAs('APPROVING', 202);
    const first = open();
    await screen.findByText(T.processing);
    await waitFor(() => expect(stateOf(first)).toEqual(orderMarkState(ORDER_ID, ACCEPTED)));
    status = 'PENDING';
    reload(first);
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    noButtons();
  });

  it('서버가 완료라고 하면 저장된 표시와 관계없이 완료를 보인다', async () => {
    sessionStorage.setItem(ORDER_MARKS_KEY, JSON.stringify({ [ORDER_ID]: { memberId: 7, ...ACCEPTED } }));
    status = 'COMPLETED';
    open(PATH);
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(storedMarks()).toBeNull();
  });
});

describe('처리 중', () => {
  beforeEach(() => {
    respondConfirm = confirmedAs('APPROVING', 202);
  });

  it('202면 다시 결제하지 말라고 안내하고, 조회한 최종 상태로 바꾼 뒤 표시를 지운다', async () => {
    const app = open();
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    noButtons();
    await waitFor(() => expect(stateOf(app)).toEqual(orderMarkState(ORDER_ID, ACCEPTED)));
    expectNoSecret(app);
    status = 'COMPLETED';
    returnToTab();
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    await waitFor(() => expect(stateOf(app)).toBeNull());
    expect(count(CONFIRM)).toBe(1);
  });

  it('202를 받은 뒤 새로고침해 PENDING이 조회돼도 처리 중을 유지한다. 재승인·이어서 결제하기·취소가 없다', async () => {
    const first = open();
    await screen.findByText(T.processing);
    await waitFor(() => expect(stateOf(first)).not.toBeNull());
    status = 'PENDING';
    const app = reload(first);
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    noButtons();
    returnToTab();
    await waitFor(() => expect(count(GET)).toBe(2));
    expect(screen.getByText(T.processing)).toBeInTheDocument();
    noButtons();
    expect([count(CONFIRM), count(CANCEL), count(CREATE)]).toEqual([1, 0, 0]);

    status = 'FAILED';
    returnToTab();
    expect(await screen.findByText(T.ended.FAILED)).toBeInTheDocument();
    await waitFor(() => expect(stateOf(app)).toBeNull());
  });

  it('자동 조회가 끝나면 결제 실패가 아니라고 안내하고 다시 확인을 보인다', async () => {
    const { user } = open();
    await screen.findByText(T.processing);
    respondGet = () => HttpResponse.json({ wrong: true });
    returnToTab();
    const recheck = await screen.findByRole('button', { name: T.recheck });
    expect(screen.getByText(T.processingStopped)).toBeInTheDocument();
    respondGet = () => orderJson();
    status = 'COMPLETED';
    await user.click(recheck);
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
  });

  it('처리 중에 로그인이 만료되면 로그인으로 보내고 더 조회하지 않는다', async () => {
    const app = open();
    await screen.findByText(T.processing);
    respondGet = () => problem(401, 'AUTH_UNAUTHENTICATED');
    server.use(
      http.get('*/api/v1/members/me', () => problem(401, 'AUTH_UNAUTHENTICATED')),
      http.post('*/api/v1/auth/refresh', () => problem(401, 'AUTH_REFRESH_INVALID')),
    );
    returnToTab();
    await waitFor(() => expect(app.router.state.location.pathname).toBe('/login'));
    returnToTab();
    expect(count(GET)).toBe(1);
  });
});

describe('paymentKey 없이 들어옴', () => {
  it('새로고침한 PENDING은 새 주문 없이 같은 주문으로 이어서 결제한다', async () => {
    const { user } = open(PATH);
    await user.click(await screen.findByRole('button', { name: T.resume }));
    await waitFor(() => expect(button(T.pay)).toBeEnabled());
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
    expect(toss.requestPayment.mock.calls[0]![0]).toMatchObject({ orderId: ORDER_ID });
    expect([count(CONFIRM), count(CREATE)]).toEqual([0, 0]);
  });

  it('취소하면 취소한 주문으로 안내한다', async () => {
    const { user } = open(PATH);
    await user.click(await screen.findByRole('button', { name: T.cancel }));
    expect(await screen.findByText(T.ended.CANCELED)).toBeInTheDocument();
    expect(button(T.restart)).toBeInTheDocument();
  });

  it.each([
    ['이어서 결제하기', T.resume],
    ['후원 취소', T.cancel],
  ])('%s를 누르는 사이 늦은 승인이 먼저 처리됐으면 실패로 단정하지 않고 실제 상태를 보인다', async (_, name) => {
    const { user } = open(PATH);
    const control = await screen.findByRole('button', { name });
    status = 'APPROVING';
    respondCancel = () => problem(409, 'DONATION_ORDER_NOT_CANCELABLE');
    await user.click(control);
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    noButtons();
    status = 'COMPLETED';
    returnToTab();
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
  });

  it('위젯을 그린 뒤 결제 직전에 상태가 바뀌어도 실제 상태를 보이고 결제를 요청하지 않는다', async () => {
    const { user } = open(PATH);
    await user.click(await screen.findByRole('button', { name: T.resume }));
    await waitFor(() => expect(button(T.pay)).toBeEnabled());
    status = 'COMPLETED';
    await user.click(button(T.pay));
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(toss.requestPayment).not.toHaveBeenCalled();
  });

  it('클라이언트 키가 없으면 취소만 할 수 있다', async () => {
    config.TOSS_CLIENT_KEY = null;
    open(PATH);
    expect(await screen.findByRole('button', { name: T.cancel })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: T.resume })).toBeNull();
  });

  it('주문을 확인하지 못하면 결제 실패로 보이지 않고 다시 확인하게 한다', async () => {
    respondGet = () => problem(503, 'AUTH_SESSION_STORE_UNAVAILABLE');
    const { user } = open(PATH);
    const recheck = await screen.findByRole('button', { name: T.recheck });
    expect(screen.getByRole('alert')).toHaveTextContent(T.unchecked);
    respondGet = () => orderJson();
    status = 'COMPLETED';
    await user.click(recheck);
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
  });

  it('없는 주문이거나 주문 ID 형식이 아니면 주문이 없다고 한다', async () => {
    respondGet = () => problem(404, 'DONATION_ORDER_NOT_FOUND');
    const app = open(PATH);
    expect(await screen.findByText(T.orderNotFound)).toBeInTheDocument();
    app.view.unmount();
    seen = [];
    open('/app/donations/1/success?paymentKey=x&orderId=1&amount=5000');
    expect(await screen.findByText(T.orderNotFound)).toBeInTheDocument();
    expect(seen.filter((line) => line.includes('/donations'))).toEqual([]);
  });
});

describe('후원 기능이 꺼진 빌드(클라이언트 키 없음, FE-D222)', () => {
  beforeEach(() => {
    config.TOSS_CLIENT_KEY = null;
  });

  it('유효한 성공 주소로 들어와도 승인하지 않고, 결제되지 않은 주문은 취소만 할 수 있다', async () => {
    const app = open();
    const cancel = await screen.findByRole('button', { name: T.cancel });
    expect(screen.getAllByRole('button')).toEqual([cancel]);
    await waitFor(() => expect(app.router.state.location.search).toBe(''));
    expectNoSecret(app);
    await app.user.click(cancel);
    expect(await screen.findByText(T.ended.CANCELED)).toBeInTheDocument();
    expect(count(CANCEL)).toBe(1);
    expect(count(CONFIRM)).toBe(0);
  });

  it.each([
    ['COMPLETED', T.completed],
    ['UNKNOWN', T.processing],
  ])('유효한 성공 주소의 주문이 이미 %s이면 승인 없이 조회한 상태를 보인다', async (current, text) => {
    status = current;
    open();
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(count(GET)).toBeGreaterThan(0);
    expect(count(CONFIRM)).toBe(0);
  });
});

describe('결제 정보 불일치', () => {
  const OTHER_ORDER = `${PATH}?orderId=${OTHER_ID}&paymentKey=${SECRET}&amount=5000`;

  it('다른 주문의 값이면 승인하지 않고, PENDING이거나 새로고침해도 결제·취소가 없다', async () => {
    const first = open(OTHER_ORDER);
    expect(await screen.findByText(T.stillPending)).toBeInTheDocument();
    expect(screen.getByText(T.mismatch)).toBeInTheDocument();
    noButtons();
    await waitFor(() => expect(stateOf(first)).toEqual(orderMarkState(ORDER_ID, MISMATCHED)));
    expectNoSecret(first);

    reload(first);
    expect(await screen.findByText(T.stillPending)).toBeInTheDocument();
    expect(screen.getByText(T.mismatch)).toBeInTheDocument();
    noButtons();
    expect(count(CONFIRM)).toBe(0);
  });

  it('로그인 확인이 끝나기 전에 새로고침해도 불일치를 잃지 않는다', async () => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    server.use(
      http.get('*/api/v1/members/me', async () => {
        await gate;
        return HttpResponse.error();
      }, { once: true }),
    );
    const first = open(OTHER_ORDER);
    await waitFor(() => expect(first.router.state.location.search).toBe(''));
    expect(stateOf(first)).toEqual(orderMarkState(ORDER_ID, MISMATCHED));
    reload(first);
    release();
    expect(await screen.findByText(T.stillPending)).toBeInTheDocument();
    noButtons();
  });

  it('서버가 금액 불일치로 거부해도 이미 완료된 주문이면 완료를 함께 보인다', async () => {
    respondConfirm = () => {
      status = 'COMPLETED';
      return problem(409, 'DONATION_AMOUNT_MISMATCH');
    };
    open();
    expect(await screen.findByText(T.completed)).toBeInTheDocument();
    expect(screen.getByText(T.mismatch)).toBeInTheDocument();
  });

  it('끝난 주문이어도 다시 후원하기를 보이지 않는다', async () => {
    status = 'EXPIRED';
    open(OTHER_ORDER);
    expect(await screen.findByText(T.ended.EXPIRED)).toBeInTheDocument();
    noButtons();
  });
});

describe('두 표시가 겹침 (FE-D221)', () => {
  const MISMATCH = `${PATH}?orderId=${OTHER_ID}&paymentKey=${SECRET}&amount=5000`;

  it('202를 받은 주문의 잘못된 성공 주소를 열어도 불일치를 알리면서 처리 중으로 조회하고, 최종 상태에서 202 표시만 지운다', async () => {
    respondConfirm = confirmedAs('APPROVING', 202);
    const first = open();
    await screen.findByText(T.processing);
    first.view.unmount();
    status = 'PENDING';
    const second = open(MISMATCH);
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    expect(screen.getByText(T.mismatch)).toBeInTheDocument();
    noButtons();
    expect(marksOf()).toEqual({ accepted: true, mismatch: true });

    const app = reload(second);
    expect(await screen.findByText(T.processing)).toBeInTheDocument();
    status = 'FAILED';
    returnToTab();
    expect(await screen.findByText(T.ended.FAILED)).toBeInTheDocument();
    expect(screen.getByText(T.mismatch)).toBeInTheDocument();
    noButtons();
    await waitFor(() => expect(stateOf(app)).toEqual(orderMarkState(ORDER_ID, MISMATCHED)));
    expect(marksOf()).toEqual(MISMATCHED);
    expect(count(CONFIRM)).toBe(1);
    expectNoSecret(app);
  });
});

describe('표시가 있는 주문의 실패 주소 (FE-D221)', () => {
  const FAIL = `/app/donations/${ORDER_ID}/fail?code=PAY_PROCESS_CANCELED`;
  const store = (marks: typeof ACCEPTED, owner = 7) => sessionStorage.setItem(ORDER_MARKS_KEY, JSON.stringify({ [ORDER_ID]: { memberId: owner, ...marks } }));
  /** 후원 화면에서 실패 주소로 간다. 앞 기록이 있어 replace인지 알 수 있다. */
  const openFail = async () => {
    const app = open('/app/broadcasts/5/donation');
    await screen.findByRole('button', { name: T.next });
    await act(() => app.router.navigate(FAIL));
    return app;
  };

  it.each([
    ['202', ACCEPTED, T.processing],
    ['불일치', MISMATCHED, T.stillPending],
    ['둘 다', { accepted: true, mismatch: true }, T.processing],
  ])('%s 표시가 있으면 결과 화면으로 바꿔 실제 상태만 보이고, 뒤로 가도 실패 화면이 없다', async (_, marks, text) => {
    store(marks);
    const app = await openFail();
    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(app.router.state.location.pathname).toBe(PATH);
    expect(app.router.state.historyAction).toBe('REPLACE');
    noButtons();
    expect([count(CONFIRM), count(CANCEL)]).toEqual([0, 0]);

    await act(() => app.router.navigate(-1));
    await waitFor(() => expect(app.router.state.location.pathname).toBe('/app/broadcasts/5/donation'));
  });

  it('저장소에 없어도 history.state의 표시를 따른다', async () => {
    const app = open({ pathname: `/app/donations/${ORDER_ID}/fail`, state: orderMarkState(ORDER_ID, MISMATCHED) });
    expect(await screen.findByText(T.stillPending)).toBeInTheDocument();
    expect(app.router.state.location.pathname).toBe(PATH);
    expect(stateOf(app)).toEqual(orderMarkState(ORDER_ID, MISMATCHED));
  });

  it('표시가 없거나 다른 회원의 표시면 실패 화면에서 이어서 결제하거나 취소할 수 있다', async () => {
    store(MISMATCHED, 8);
    const app = open(FAIL);
    expect(await screen.findByRole('button', { name: T.resume })).toBeInTheDocument();
    expect(button(T.cancel)).toBeInTheDocument();
    expect(app.router.state.location.pathname).toBe(`/app/donations/${ORDER_ID}/fail`);
  });
});
