import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { StrictMode } from 'react';
import { createMemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AUTH_CHANNEL_NAME } from '../../features/auth/authChannel';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { DONATION_TEXT as T } from '../../features/donation/donationText';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { resetToss, toss } from '../../test/fakeTossSdk';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T115: 후원 폼·결제 요청·결제 포기 보고(FE-D206~FE-D214). 실제 라우터·인증·공통 Client로 띄우고 Toss SDK만 대역이다.
vi.mock('@tosspayments/tosspayments-sdk', async () => (await import('../../test/fakeTossSdk')).tossSdkModule);
const config = vi.hoisted(() => ({ TOSS_CLIENT_KEY: 'test_gck_fake' as string | null }));
vi.mock('../../features/donation/donationConfig', () => config);
// 방송 상세의 시청 연결(WebRTC)은 jsdom에 없다. 진입 링크 연결만 본다
vi.mock('../../features/streaming/WatchPlayer', () => ({ WatchPlayer: () => null }));
vi.mock('../../features/chat/ChatPanel', () => ({ ChatPanel: () => null }));

const PROBLEM = { 'Content-Type': 'application/problem+json' };
const problem = (status: number, code: string, headers: Record<string, string> = {}) =>
  HttpResponse.json({ status, code }, { status, headers: { ...PROBLEM, ...headers } });
const ORDER_ID = '7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f';
const OTHER_ID = '0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b';
const UUID = /^[0-9a-f-]{36}$/;

interface OrderBody {
  broadcastId: number;
  amount: number;
  message: string | null;
  clientRequestId: string;
  expectedMemberId: number;
}
let bodies: OrderBody[];
let seen: string[];
let memberId: number;
let broadcast: { status: string; ownerId: number };
/** 서버의 주문 상태. 조회·포기 응답이 이 값을 쓴다. */
let order: { status: string; amount: number; message: string | null; broadcastId: number };
let respondCreate: () => Response | Promise<Response>;
let respondGet: () => Response | Promise<Response>;
let respondCancel: () => Response | Promise<Response>;
const orderBody = (over: Record<string, unknown> = {}) => ({
  orderId: ORDER_ID,
  ...order,
  expiresAt: '2026-12-24T01:30:00Z',
  createdAt: '2026-12-24T01:00:00Z',
  ...over,
});
const count = (line: string) => seen.filter((s) => s === line).length;
const CREATE = 'POST /api/v1/donations/orders';
const GET = `GET /api/v1/donations/orders/${ORDER_ID}`;
const CANCEL = `POST /api/v1/donations/orders/${ORDER_ID}/cancel`;

beforeEach(() => {
  resetToss();
  localStorage.clear();
  sessionStorage.clear();
  config.TOSS_CLIENT_KEY = 'test_gck_fake';
  document.cookie = 'XSRF-TOKEN=t; path=/';
  bodies = [];
  seen = [];
  memberId = 7;
  broadcast = { status: 'LIVE', ownerId: 100 };
  order = { status: 'PENDING', amount: 5000, message: '응원해요', broadcastId: 5 };
  respondCreate = () => HttpResponse.json(orderBody(), { status: 201 });
  respondGet = () => HttpResponse.json(orderBody());
  respondCancel = () => {
    order.status = 'CANCELED';
    return HttpResponse.json(orderBody());
  };
  server.use(
    http.all('*/api/*', ({ request }) => {
      seen.push(`${request.method} ${new URL(request.url).pathname}`);
    }),
    http.get('*/api/v1/members/me', () =>
      HttpResponse.json({ memberId, accountType: 'LOCAL', username: 'u', email: 'u@example.com', emailVerified: true, nickname: '회원', role: 'USER', accountStatus: 'ACTIVE' }),
    ),
    http.get('*/api/v1/broadcasts/:id', ({ params }) =>
      HttpResponse.json({
        id: Number(params.id),
        ownerId: broadcast.ownerId,
        ownerNickname: '방송자',
        title: '방송 제목',
        description: null,
        status: broadcast.status,
        startedAt: broadcast.status === 'READY' ? null : '2026-12-24T00:00:00Z',
        interruptedAt: null,
        reconnectDeadlineAt: null,
        endedAt: broadcast.status === 'ENDED' ? '2026-12-24T00:30:00Z' : null,
        createdAt: '2026-12-24T00:00:00Z',
      }),
    ),
    http.post('*/api/v1/donations/orders', async ({ request }) => {
      const body = (await request.json()) as OrderBody;
      bodies.push(body);
      order = { ...order, amount: body.amount, message: body.message };
      return respondCreate();
    }),
    http.get('*/api/v1/donations/orders/:orderId', () => respondGet()),
    http.post('*/api/v1/donations/orders/:orderId/cancel', () => respondCancel()),
  );
});

function open(path = '/app/broadcasts/5/donation') {
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(
    <StrictMode>
      <AppProviders router={router} adapter={adapter} client={apiClient} />
    </StrictMode>,
  );
  return { router, fake, user: userEvent.setup() };
}
const button = (name: string) => screen.getByRole('button', { name });
const pathOf = (router: ReturnType<typeof createMemoryRouter>) => router.state.location.pathname + router.state.location.search;

async function fill(user: ReturnType<typeof userEvent.setup>, amount = '5000', message = '응원해요') {
  const amountInput = await screen.findByLabelText(T.amountLabel);
  await user.clear(amountInput);
  await user.type(amountInput, amount);
  await user.clear(screen.getByLabelText(T.messageLabel));
  if (message !== '') await user.type(screen.getByLabelText(T.messageLabel), message);
}
/** 주문을 만들고 결제위젯이 그려질 때까지 간다. */
async function toPayment() {
  const app = open();
  await fill(app.user);
  await app.user.click(button(T.next));
  await waitFor(() => expect(button(T.pay)).toBeEnabled());
  return app;
}
const sdkError = (code: string, orderId?: string) => Object.assign(new Error('sdk'), { code, ...(orderId === undefined ? {} : { orderId }) });

describe('주문 생성', () => {
  it('금액·메시지로 주문을 만들고, 서버가 준 주문 ID와 금액으로 결제를 요청한다', async () => {
    const { user } = await toPayment();
    expect(bodies).toEqual([{ broadcastId: 5, amount: 5000, message: '응원해요', clientRequestId: expect.stringMatching(UUID) as string, expectedMemberId: 7 }]);
    expect(toss.setAmount).toHaveBeenLastCalledWith({ value: 5000, currency: 'KRW' });

    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
    expect(toss.requestPayment.mock.calls[0]![0]).toEqual({
      orderId: ORDER_ID,
      orderName: T.orderName,
      successUrl: `${window.location.origin}/app/donations/${ORDER_ID}/success`,
      failUrl: `${window.location.origin}/app/donations/${ORDER_ID}/fail`,
    });
    expect(count(GET)).toBe(1); // 결제 요청 직전 만료 확인 한 번
  });

  it('메시지는 없어도 되고, 범위 밖 금액은 보내지 않는다', async () => {
    const { user } = open();
    await fill(user, '999', '');
    await user.click(button(T.next));
    expect(screen.getByText(T.amountProblem.range)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(T.fieldSummary);
    expect(screen.getByLabelText(T.amountLabel)).toHaveFocus();
    expect(bodies).toEqual([]);

    await fill(user, '1,000', '');
    expect(screen.queryByText(T.fieldSummary)).toBeNull(); // 고치면 칸 오류와 함께 사라진다
    await user.click(button(T.next));
    await waitFor(() => expect(bodies).toHaveLength(1));
    expect(bodies[0]).toMatchObject({ amount: 1000, message: null });
  });

  it('규칙에 어긋난 메시지는 보내지 않는다', async () => {
    const { user } = open();
    await fill(user, '1000', '');
    await user.click(screen.getByLabelText(T.messageLabel));
    await user.paste('가'.repeat(301));
    await user.click(button(T.next));
    expect(screen.getByText(T.messageProblem.tooLong)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(T.fieldSummary);
    expect(screen.getByLabelText(T.messageLabel)).toHaveFocus();
    expect(bodies).toEqual([]);
  });

  it('요청이 진행 중이면 다시 눌러도 한 번만 보낸다', async () => {
    let release!: () => void;
    respondCreate = () => new Promise<Response>((resolve) => (release = () => resolve(HttpResponse.json(orderBody(), { status: 201 }))));
    const { user } = open();
    await fill(user);
    await user.dblClick(button(T.next));
    await user.type(screen.getByLabelText(T.amountLabel), '{Enter}');
    await waitFor(() => expect(count(CREATE)).toBe(1));
    await act(async () => release());
    await screen.findByRole('button', { name: T.pay });
    expect(count(CREATE)).toBe(1);
  });

  it('결과를 모르면 같은 내용은 같은 키로, 내용을 바꾸면 새 키로 다시 요청한다', async () => {
    respondCreate = () => new HttpResponse(null, { status: 502 });
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    expect(await screen.findByRole('alert')).toHaveTextContent(T.failure.unknown);
    await user.click(button(T.next));
    await waitFor(() => expect(bodies).toHaveLength(2));
    expect(bodies[1]!.clientRequestId).toBe(bodies[0]!.clientRequestId);

    await waitFor(() => expect(button(T.next)).toHaveAttribute('aria-disabled', 'false'));
    await fill(user, '6000');
    await user.click(button(T.next));
    await waitFor(() => expect(bodies).toHaveLength(3));
    expect(bodies[2]!.clientRequestId).not.toBe(bodies[0]!.clientRequestId);
  });

  it.each([
    ['DONATION_BROADCAST_NOT_LIVE', 409, T.failure.notLive],
    ['DONATION_SELF_NOT_ALLOWED', 409, T.failure.self],
    ['DONATION_RECIPIENT_UNAVAILABLE', 409, T.failure.recipientUnavailable],
    ['COMMON_RATE_LIMIT_UNAVAILABLE', 503, T.failure.notSaved],
  ])('%s 거부는 사유를 보이고 입력을 남긴다', async (code, status, text) => {
    respondCreate = () => problem(status, code);
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    expect(await screen.findByRole('alert')).toHaveTextContent(text);
    expect(screen.getByLabelText(T.amountLabel)).toHaveValue('5000');
    expect(toss.load).not.toHaveBeenCalled();
  });

  it('요청 제한이면 기다릴 시간을 안내하고 그동안 보내지 않는다', async () => {
    respondCreate = () => problem(429, 'COMMON_TOO_MANY_REQUESTS', { 'Retry-After': '120' });
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    expect(await screen.findByRole('alert')).toHaveTextContent('약 2분');
    await user.click(button(T.next));
    expect(count(CREATE)).toBe(1);
  });

  it('키 충돌이면 다음 요청은 새 키를 쓴다', async () => {
    respondCreate = () => problem(409, 'DONATION_REQUEST_ID_CONFLICT');
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    await screen.findByRole('alert');
    await user.click(button(T.next));
    await waitFor(() => expect(bodies).toHaveLength(2));
    expect(bodies[1]!.clientRequestId).not.toBe(bodies[0]!.clientRequestId);
  });

  it.each(['FAILED', 'CANCELED', 'EXPIRED'])('기존 주문이 %s면 새 주문으로 다시 후원하게 한다', async (status) => {
    respondCreate = () => HttpResponse.json(orderBody({ status }), { status: 200 });
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    await user.click(await screen.findByRole('button', { name: T.restart }));
    expect(screen.getByLabelText(T.amountLabel)).toHaveValue('5000');
    expect(screen.getByLabelText(T.messageLabel)).toHaveValue('응원해요');
    expect(toss.load).not.toHaveBeenCalled();
    await user.click(button(T.next));
    await waitFor(() => expect(bodies).toHaveLength(2));
    expect(bodies[1]!.clientRequestId).not.toBe(bodies[0]!.clientRequestId);
  });

  it.each(['APPROVING', 'COMPLETED', 'UNKNOWN', 'REFUNDED'])('기존 주문이 %s면 다시 결제하도록 유도하지 않는다', async (status) => {
    respondCreate = () => HttpResponse.json(orderBody({ status }), { status: 200 });
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    expect(await screen.findByText(T.settled)).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
    expect(toss.load).not.toHaveBeenCalled();
  });
});

describe('회원과 자격', () => {
  it('회원 불일치면 재인증으로 보내고 이 화면으로 돌아오게 한다', async () => {
    respondCreate = () => problem(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH');
    const { user, router } = open();
    await fill(user);
    await user.click(button(T.next));
    await waitFor(() => expect(pathOf(router)).toBe(`/login?${new URLSearchParams({ from: '/app/broadcasts/5/donation' }).toString()}`));
  });

  it.each([
    ['로그아웃하면', 'logout', 7],
    ['다른 회원으로 로그인하면', 'login', 8],
  ])('요청 중 다른 탭에서 %s 늦은 주문 응답이 화면을 바꾸지 않는다', async (_, type, nextMember) => {
    let release!: () => void;
    respondCreate = () => new Promise<Response>((resolve) => (release = () => resolve(HttpResponse.json(orderBody(), { status: 201 }))));
    const { user, router, fake } = open();
    await fill(user);
    await user.click(button(T.next));
    await waitFor(() => expect(count(CREATE)).toBe(1));
    memberId = nextMember;
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type, id: crypto.randomUUID(), sender: 'other-tab' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    await act(async () => release());
    expect(router.state.location.pathname).toBe('/login');
    expect(toss.load).not.toHaveBeenCalled();
  });

  it('본인 방송이면 폼을 보이지 않는다', async () => {
    broadcast.ownerId = 7;
    open();
    expect(await screen.findByRole('alert')).toHaveTextContent(T.failure.self);
    expect(screen.queryByLabelText(T.amountLabel)).toBeNull();
  });

  it.each(['READY', 'INTERRUPTED', 'ENDED'])('방송이 %s면 폼 대신 다시 확인을 보인다', async (status) => {
    broadcast.status = status;
    if (status === 'INTERRUPTED') {
      server.use(
        http.get('*/api/v1/broadcasts/:id', () =>
          HttpResponse.json({
            id: 5, ownerId: 100, ownerNickname: '방송자', title: '방송 제목', description: null, status: broadcast.status,
            startedAt: '2026-12-24T00:00:00Z',
            interruptedAt: broadcast.status === 'LIVE' ? null : '2026-12-24T00:10:00Z',
            reconnectDeadlineAt: broadcast.status === 'LIVE' ? null : '2026-12-24T00:13:00Z',
            endedAt: null, createdAt: '2026-12-24T00:00:00Z',
          }),
        ),
      );
    }
    const { user } = open();
    expect(await screen.findByText(T.failure.notLive)).toBeInTheDocument();
    broadcast.status = 'LIVE';
    await user.click(button(T.recheck));
    expect(await screen.findByLabelText(T.amountLabel)).toBeInTheDocument();
  });

  it('클라이언트 키가 없으면 후원을 쓸 수 없다고만 보이고 요청하지 않는다', async () => {
    config.TOSS_CLIENT_KEY = null;
    open();
    expect(await screen.findByRole('alert')).toHaveTextContent(T.disabled);
    expect(screen.queryByLabelText(T.amountLabel)).toBeNull();
  });
});

describe('결제위젯', () => {
  it('그리지 못하면 기존 주문을 확인하고 같은 주문으로 다시 그린다', async () => {
    toss.load.mockRejectedValueOnce(new Error('script'));
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    await user.click(await screen.findByRole('button', { name: T.retry }));
    await waitFor(() => expect(button(T.pay)).toBeEnabled());
    expect(count(CREATE)).toBe(1);
    expect(count(GET)).toBe(1);
  });

  it('만료가 확인된 주문은 다시 그리지 않고 새 주문을 안내한다', async () => {
    toss.load.mockRejectedValueOnce(new Error('script'));
    const { user } = open();
    await fill(user);
    await user.click(button(T.next));
    const retry = await screen.findByRole('button', { name: T.retry });
    const loads = toss.load.mock.calls.length;
    order.status = 'EXPIRED';
    await user.click(retry);
    expect(await screen.findByText(T.ended.EXPIRED)).toBeInTheDocument();
    expect(button(T.restart)).toBeInTheDocument();
    expect(toss.load).toHaveBeenCalledTimes(loads);
  });

  it('만료가 확인된 주문으로 결제를 요청하지 않는다', async () => {
    const { user } = await toPayment();
    order.status = 'EXPIRED';
    await user.click(button(T.pay));
    expect(await screen.findByText(T.ended.EXPIRED)).toBeInTheDocument();
    expect(toss.requestPayment).not.toHaveBeenCalled();
  });

  it('만료를 확인하지 못하면 결제를 요청하지 않고, 다시 누르면 이어 간다', async () => {
    const { user } = await toPayment();
    const normal = respondGet;
    respondGet = () => new HttpResponse(null, { status: 502 });
    await user.click(button(T.pay));
    expect(await screen.findByRole('alert')).toHaveTextContent(T.checkFailed);
    expect(toss.requestPayment).not.toHaveBeenCalled();
    respondGet = normal;
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
  });

  it('결제하기를 연속으로 눌러도 진행 중인 결제 요청은 하나다', async () => {
    toss.requestPayment.mockReturnValue(new Promise(() => undefined));
    const { user } = await toPayment();
    await user.dblClick(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
    await user.click(button(T.pay));
    expect(toss.requestPayment).toHaveBeenCalledTimes(1);
    expect(count(GET)).toBe(1);
  });

  it.each([
    ['NEED_AGREEMENT_WITH_REQUIRED_TERMS', T.payError.agreement],
    ['NOT_SELECTED_PAYMENT_METHOD', T.payError.method],
    ['NEED_CARD_PAYMENT_DETAIL', T.payError.card],
    ['USER_CANCEL', T.payError.canceled],
    ['PAY_PROCESS_CANCELED', T.payError.other],
    ['PAY_PROCESS_ABORTED', T.payError.other],
    ['REJECT_CARD_COMPANY', T.payError.other],
    ['SOMETHING_NEW', T.payError.other],
  ])('%s는 보고하지 않고 주문을 유지한다', async (code, text) => {
    toss.requestPayment.mockRejectedValueOnce(sdkError(code));
    const { user } = await toPayment();
    await user.click(button(T.pay));
    expect(await screen.findByRole('alert')).toHaveTextContent(text);
    expect(count(CANCEL)).toBe(0);
    expect(button(T.pay)).toBeEnabled();
  });

  it('결제 화면에서 뒤로 돌아와 복원된 화면에서는 다시 결제할 수 있다', async () => {
    const { user } = await toPayment();
    await user.click(button(T.pay)); // 이동이 시작되면 잠금을 풀지 않는다
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
    await user.click(button(T.pay));
    expect(toss.requestPayment).toHaveBeenCalledTimes(1);
    act(() => void window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(2));
  });

  it.each(['PAY_PROCESS_CANCELED', 'USER_CANCEL'])('복원된 화면에서 이전 결제가 늦게 %s로 끝나도 새 결제의 잠금을 풀거나 주문을 취소하지 않는다', async (code) => {
    let failFirst!: (error: Error) => void;
    toss.requestPayment.mockImplementationOnce(() => new Promise((_, reject) => (failFirst = reject)));
    toss.requestPayment.mockImplementationOnce(() => new Promise(() => {}));
    const { user } = await toPayment();
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
    act(() => void window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(2));

    await act(async () => failFirst(sdkError(code)));
    expect(screen.queryByText(T.canceling)).toBeNull();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(button(T.pay)).toHaveAttribute('aria-disabled', 'true');
    await user.click(button(T.pay));
    expect(toss.requestPayment).toHaveBeenCalledTimes(2);
    expect(count(CANCEL)).toBe(0);
  });

  it('취소를 보고하는 중에 복원되면 잠금을 유지해 취소 중인 주문으로 결제하지 않는다', async () => {
    let release!: () => void;
    respondCancel = () =>
      new Promise<Response>((resolve) => {
        release = () => {
          order.status = 'CANCELED';
          resolve(HttpResponse.json(orderBody()));
        };
      });
    const { user } = await toPayment();
    await user.click(button(T.cancel));
    await waitFor(() => expect(count(CANCEL)).toBe(1));
    act(() => void window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
    expect(button(T.pay)).toHaveAttribute('aria-disabled', 'true');
    await user.click(button(T.pay));
    await act(async () => release());
    expect(await screen.findByText(T.ended.CANCELED)).toBeInTheDocument();
    expect(count(GET)).toBe(0);
    expect(toss.requestPayment).not.toHaveBeenCalled();
  });

  it.each([
    ['로그아웃하면', 'logout', 7],
    ['다른 회원으로 로그인하면', 'login', 8],
  ])('결제 직전 주문을 확인하는 중에 다른 탭에서 %s 결제를 요청하지 않는다', async (_, type, nextMember) => {
    let release!: () => void;
    respondGet = () => new Promise<Response>((resolve) => (release = () => resolve(HttpResponse.json(orderBody()))));
    const { user, router, fake } = await toPayment();
    await user.click(button(T.pay));
    await waitFor(() => expect(count(GET)).toBe(1));
    memberId = nextMember;
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type, id: crypto.randomUUID(), sender: 'other-tab' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    await act(async () => release());
    expect(toss.requestPayment).not.toHaveBeenCalled();
  });

  it('결제창이 열린 동안 다른 탭에서 로그아웃하면 늦은 SDK 오류로 취소를 보내지 않는다', async () => {
    let fail!: (error: Error) => void;
    toss.requestPayment.mockImplementationOnce(() => new Promise((_, reject) => (fail = reject)));
    const { user, router, fake } = await toPayment();
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
    act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'logout', id: crypto.randomUUID(), sender: 'other-tab' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    await act(async () => fail(sdkError('PAY_PROCESS_CANCELED')));
    expect(count(CANCEL)).toBe(0);
  });

  it.each([
    ['즉시 던진 예외', () => { throw new Error('sync'); }],
    ['코드 없는 거부', () => Promise.reject(new Error('no code'))],
    ['값 없는 거부', () => Promise.reject()],
  ])('SDK의 %s에도 잠금을 풀어 다시 결제할 수 있다', async (_, failure) => {
    toss.requestPayment.mockImplementationOnce(failure);
    const { user } = await toPayment();
    await user.click(button(T.pay));
    expect(await screen.findByRole('alert')).toHaveTextContent(T.payError.other);
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(2));
  });

  it('취소에 실패해도 잠금을 풀어 다시 결제할 수 있다', async () => {
    respondCancel = () => new HttpResponse(null, { status: 502 });
    const { user } = await toPayment();
    await user.click(button(T.cancel));
    expect(await screen.findByText(T.cancelFailed)).toBeInTheDocument();
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
  });

  it('SDK가 다른 주문 ID를 주면 보고하지 않는다', async () => {
    toss.requestPayment.mockRejectedValueOnce(sdkError('PAY_PROCESS_CANCELED', OTHER_ID));
    const { user } = await toPayment();
    await user.click(button(T.pay));
    expect(await screen.findByRole('alert')).toHaveTextContent(T.mismatch);
    expect(count(CANCEL)).toBe(0);
  });

  it('금액 수정은 포기를 보고한 뒤 입력을 채운 폼으로 돌아가고 새 키로 주문한다', async () => {
    const { user } = await toPayment();
    await user.click(button(T.edit));
    expect(await screen.findByLabelText(T.amountLabel)).toHaveValue('5000');
    expect(count(CANCEL)).toBe(1);
    await waitFor(() => expect(toss.mounted.size).toBe(0));
    await user.click(button(T.next));
    await waitFor(() => expect(bodies).toHaveLength(2));
    expect(bodies[1]!.clientRequestId).not.toBe(bodies[0]!.clientRequestId);
  });

  it('취소를 누르면 포기를 보고하고 끝났음을 보인다', async () => {
    const { user } = await toPayment();
    await user.click(button(T.cancel));
    expect(await screen.findByText(T.ended.CANCELED)).toBeInTheDocument();
    expect(count(CANCEL)).toBe(1);
  });
});

describe('실패 화면', () => {
  const fail = (query: string, id = ORDER_ID) => `/app/donations/${id}/fail${query}`;

  const CODES = ['', '?code=USER_CANCEL', '?code=NEW_CODE', `?code=UNKNOWN&orderId=${ORDER_ID}`, '?code=PAY_PROCESS_CANCELED', '?code=PAY_PROCESS_ABORTED', '?code=REJECT_CARD_COMPANY'];

  it.each(CODES)('주소 %j에 들어와도 취소하지 않고, 취소를 누르면 한 번 보고한 뒤 서버 응답으로 폼을 채운다', async (query) => {
    const { user, router } = open(fail(query));
    const cancel = await screen.findByRole('button', { name: T.cancel });
    expect(button(T.resume)).toBeInTheDocument();
    expect(count(CANCEL)).toBe(0);
    await user.click(cancel);
    await user.click(await screen.findByRole('button', { name: T.restart }));
    expect(count(CANCEL)).toBe(1);
    expect(router.state.location.pathname).toBe('/app/broadcasts/5/donation');
    expect(await screen.findByLabelText(T.amountLabel)).toHaveValue('5000');
    expect(screen.getByLabelText(T.messageLabel)).toHaveValue('응원해요');
    await user.click(button(T.next));
    await waitFor(() => expect(bodies).toHaveLength(1));
  });

  it('같은 주문으로 다시 결제하는 중에 이전 실패 화면을 다시 열어도 주문을 취소하지 않는다', async () => {
    toss.requestPayment.mockReturnValue(new Promise(() => undefined));
    const url = fail('?code=PAY_PROCESS_CANCELED');
    const { user, router } = open(url);
    await user.click(await screen.findByRole('button', { name: T.resume }));
    await waitFor(() => expect(button(T.pay)).toBeEnabled());
    await user.click(button(T.pay));
    await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));

    await act(() => router.navigate('/app/broadcasts/5/donation'));
    await screen.findByLabelText(T.amountLabel);
    await act(() => router.navigate(url));
    expect(await screen.findByRole('button', { name: T.resume })).toBeInTheDocument();
    expect(count(CANCEL)).toBe(0);
    expect(order.status).toBe('PENDING');
  });

  it.each([`?code=PAY_PROCESS_CANCELED&orderId=${OTHER_ID}`, `?code=PAY_PROCESS_CANCELED&orderId=${ORDER_ID}&orderId=${OTHER_ID}`])(
    '주문 ID가 다르면(%s) 보고하지 않고 보고 버튼도 없다',
    async (query) => {
      open(fail(query));
      expect(await screen.findByRole('alert')).toHaveTextContent(T.mismatch);
      expect(screen.queryByRole('button')).toBeNull();
      expect(count(CANCEL)).toBe(0);
    },
  );

  describe('이어서 결제하기', () => {
    it.each(CODES)('주소 %j에서 결제할 수 있는 주문이면 새 주문·포기 보고 없이 같은 주문으로 결제한다', async (query) => {
      const { user } = open(fail(query));
      await user.click(await screen.findByRole('button', { name: T.resume }));
      await waitFor(() => expect(button(T.pay)).toBeEnabled());
      expect(toss.setAmount).toHaveBeenLastCalledWith({ value: 5000, currency: 'KRW' });
      await user.click(button(T.pay));
      await waitFor(() => expect(toss.requestPayment).toHaveBeenCalledTimes(1));
      expect(toss.requestPayment.mock.calls[0]![0]).toMatchObject({ orderId: ORDER_ID });
      expect(count(CREATE)).toBe(0);
      expect(count(CANCEL)).toBe(0);
    });

    it.each(['CANCELED', 'EXPIRED', 'FAILED'] as const)('주문이 %s면 위젯을 그리지 않고 새 후원을 안내한다', async (status) => {
      order.status = status;
      const { user } = open(fail(''));
      await user.click(await screen.findByRole('button', { name: T.resume }));
      expect(await screen.findByText(T.ended[status])).toBeInTheDocument();
      expect(button(T.restart)).toBeInTheDocument();
      expect(toss.load).not.toHaveBeenCalled();
    });

    it.each(['APPROVING', 'COMPLETED', 'UNKNOWN', 'REFUNDED'])('주문이 %s면 다시 결제하도록 유도하지 않는다', async (status) => {
      order.status = status;
      const { user } = open(fail(''));
      await user.click(await screen.findByRole('button', { name: T.resume }));
      expect(await screen.findByText(T.settled)).toBeInTheDocument();
      expect(screen.queryByRole('button')).toBeNull();
      expect(toss.load).not.toHaveBeenCalled();
    });

    it('주문을 확인하지 못하면 위젯을 그리지 않고, 다시 누르면 이어 간다', async () => {
      const normal = respondGet;
      respondGet = () => new HttpResponse(null, { status: 502 });
      const { user } = open(fail(''));
      await user.click(await screen.findByRole('button', { name: T.resume }));
      expect(await screen.findByRole('alert')).toHaveTextContent(T.checkFailed);
      expect(toss.load).not.toHaveBeenCalled();
      respondGet = normal;
      await user.click(button(T.resume));
      expect(await screen.findByRole('button', { name: T.pay })).toBeInTheDocument();
    });

    it('확인하는 동안에는 겹쳐 조회하지 않고 취소도 보내지 않는다', async () => {
      let release!: () => void;
      respondGet = () => new Promise<Response>((resolve) => (release = () => resolve(HttpResponse.json(orderBody()))));
      const { user } = open(fail(''));
      await user.dblClick(await screen.findByRole('button', { name: T.resume }));
      await user.click(button(T.cancel));
      await waitFor(() => expect(count(GET)).toBe(1));
      await act(async () => release());
      expect(await screen.findByRole('button', { name: T.pay })).toBeInTheDocument();
      expect(count(GET)).toBe(1);
      expect(count(CANCEL)).toBe(0);
    });

    it('이어서 결제하다 금액 수정을 누르면 포기를 보고하고 입력을 채운 폼으로 간다', async () => {
      const { user, router } = open(fail(''));
      await user.click(await screen.findByRole('button', { name: T.resume }));
      await user.click(await screen.findByRole('button', { name: T.edit }));
      expect(await screen.findByLabelText(T.amountLabel)).toHaveValue('5000');
      expect(router.state.location.pathname).toBe('/app/broadcasts/5/donation');
      expect(count(CANCEL)).toBe(1);
    });

    it('이어서 결제하다 후원을 취소하면 끝났음을 보인다', async () => {
      const { user } = open(fail(''));
      await user.click(await screen.findByRole('button', { name: T.resume }));
      await user.click(await screen.findByRole('button', { name: T.cancel }));
      expect(await screen.findByText(T.ended.CANCELED)).toBeInTheDocument();
    });

    it('취소하지 못해도 이어서 결제할 수 있다', async () => {
      respondCancel = () => new HttpResponse(null, { status: 502 });
      const { user } = open(fail('?code=NEW_CODE'));
      await user.click(await screen.findByRole('button', { name: T.cancel }));
      expect(await screen.findByRole('button', { name: T.retry })).toBeInTheDocument();
      await user.click(button(T.resume));
      expect(await screen.findByRole('button', { name: T.pay })).toBeInTheDocument();
      expect(count(CANCEL)).toBe(1);
    });

    it('클라이언트 키가 없으면 취소만 할 수 있다', async () => {
      config.TOSS_CLIENT_KEY = null;
      open(fail(''));
      await screen.findByRole('button', { name: T.cancel });
      expect(screen.queryByRole('button', { name: T.resume })).toBeNull();
    });
  });

  it('보고에 실패하면 자동으로 반복하지 않고 다시 시도를 보인다', async () => {
    const normal = respondCancel;
    respondCancel = () => new HttpResponse(null, { status: 502 });
    const { user } = open(fail('?code=PAY_PROCESS_CANCELED'));
    await user.click(await screen.findByRole('button', { name: T.cancel }));
    const retry = await screen.findByRole('button', { name: T.retry });
    expect(count(CANCEL)).toBe(1);
    respondCancel = normal;
    await user.click(retry);
    expect(await screen.findByText(T.ended.CANCELED)).toBeInTheDocument();
    expect(count(CANCEL)).toBe(2);
  });

  it('취소할 수 없는 주문은 조회한 상태를 보인다. 만료면 다시 후원, 완료면 재결제를 유도하지 않는다', async () => {
    respondCancel = () => problem(409, 'DONATION_ORDER_NOT_CANCELABLE');
    order.status = 'EXPIRED';
    const first = open(fail('?code=PAY_PROCESS_CANCELED'));
    await first.user.click(await screen.findByRole('button', { name: T.cancel }));
    expect(await screen.findByText(T.ended.EXPIRED)).toBeInTheDocument();
    expect(button(T.restart)).toBeInTheDocument();
    order.status = 'COMPLETED';
    await act(() => first.router.navigate(`/app/donations/${OTHER_ID}/fail`));
    respondGet = () => HttpResponse.json(orderBody({ orderId: OTHER_ID }));
    await first.user.click(await screen.findByRole('button', { name: T.cancel }));
    expect(await screen.findByText(T.settled)).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('없는 주문과 형식이 틀린 주문 ID는 찾을 수 없다고 보인다', async () => {
    respondCancel = () => problem(404, 'DONATION_ORDER_NOT_FOUND');
    const { user, router } = open(fail('?code=PAY_PROCESS_CANCELED'));
    await user.click(await screen.findByRole('button', { name: T.cancel }));
    expect(await screen.findByText(T.orderNotFound)).toBeInTheDocument();
    seen = [];
    await act(() => router.navigate(fail('?code=PAY_PROCESS_CANCELED', 'abc')));
    expect(await screen.findByText(T.orderNotFound)).toBeInTheDocument();
    expect(seen).toEqual([]);
  });

  it('Toss가 준 message는 보이지 않는다', async () => {
    open(fail('?code=NEW_CODE&message=EVIL'));
    await screen.findByRole('button', { name: T.cancel });
    expect(document.body).not.toHaveTextContent('EVIL');
  });
});

describe('방송 상세의 진입 링크', () => {
  beforeEach(() => {
    server.use(
      http.get('*/api/v1/broadcasts/:id/viewers', () => HttpResponse.json({ broadcastId: 5, viewerCount: 0 })),
      http.get('*/api/v1/broadcasts/:id/comments', () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    );
  });

  it('LIVE 방송에서 다른 회원에게 후원 화면 링크를 보인다', async () => {
    open('/broadcasts/5');
    expect(await screen.findByRole('link', { name: T.enter })).toHaveAttribute('href', '/app/broadcasts/5/donation');
  });

  it('방송자에게는 보이지 않는다', async () => {
    broadcast.ownerId = 7;
    open('/broadcasts/5');
    await screen.findByRole('heading', { name: '방송 제목' });
    await waitFor(() => expect(count('GET /api/v1/members/me')).toBeGreaterThan(0));
    await act(async () => undefined);
    expect(screen.queryByRole('link', { name: T.enter })).toBeNull();
  });
});

describe('성공 임시 화면', () => {
  const success = `/app/donations/${ORDER_ID}/success?paymentType=NORMAL&orderId=${ORDER_ID}&paymentKey=pk_secret&amount=5000`;

  it('후원이 끝나지 않았다고 안내하고 donation API를 부르지 않는다', async () => {
    const { router } = open(success);
    expect(await screen.findByText(T.notCompleted)).toBeInTheDocument();
    expect(seen.filter((line) => line.includes('/donations'))).toEqual([]);
    expect(pathOf(router)).toBe(`/app/donations/${ORDER_ID}/success`);
  });

  it('로그인이 필요하면 복귀 주소에 paymentKey를 남기지 않는다', async () => {
    server.use(
      http.get('*/api/v1/members/me', () => problem(401, 'AUTH_UNAUTHENTICATED')),
      http.post('*/api/v1/auth/refresh', () => problem(401, 'AUTH_REFRESH_INVALID')),
    );
    const { router } = open(success);
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(pathOf(router)).toBe(`/login?${new URLSearchParams({ from: `/app/donations/${ORDER_ID}/success` }).toString()}`);
  });
});
