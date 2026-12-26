import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { AUTO_CHECK_LIMIT_MS, CHECK_INTERVAL_MS, createConfirmSession, type ConfirmView } from './confirmSession';
import type { DonationOrder, DonationOrderStatus, DonationPayment } from './donationApi';
import type { OrderMarks } from './paymentReturn';

// FE-T116: 승인 요청, 결과 확인, 처리 중 조회(FE-D215~FE-D218). 시간과 응답 순서를 정확히 만들려고 요청 함수만 대역이다.
const PAYMENT: DonationPayment = { paymentKey: 'pk_1', amount: 5000 };
const order = (status: DonationOrderStatus): DonationOrder => ({
  orderId: '7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f',
  broadcastId: 5,
  amount: 5000,
  message: null,
  status,
  expiresAt: '2026-12-25T01:30:00Z',
  createdAt: '2026-12-25T01:00:00Z',
});
const http = (status: number, code: string) => new ApiError({ kind: 'http', status, problem: { code, fieldErrors: [] } });
const fail = (failure: ApiFailure) => new ApiError(failure);
const TIMEOUT = fail({ kind: 'timeout' });
const NETWORK = fail({ kind: 'network' });
const SIGNED_OUT = http(401, 'AUTH_UNAUTHENTICATED');
const NONE: OrderMarks = { accepted: false, mismatch: false };
const ACCEPTED: OrderMarks = { accepted: true, mismatch: false };
const MISMATCH: OrderMarks = { accepted: false, mismatch: true };
const BOTH: OrderMarks = { accepted: true, mismatch: true };

/** 응답을 테스트가 정하는 요청 대역. */
function deferred<A extends unknown[]>() {
  const waiting: { resolve: (order: DonationOrder) => void; reject: (error: Error) => void }[] = [];
  const call = vi.fn<(...args: A) => Promise<DonationOrder>>(() => new Promise((resolve, reject) => waiting.push({ resolve, reject })));
  const settle = async (result: DonationOrderStatus | Error) => {
    const next = waiting.shift();
    if (next === undefined) throw new Error('기다리는 요청이 없다');
    if (result instanceof Error) next.reject(result);
    else next.resolve(order(result));
    await vi.advanceTimersByTimeAsync(0);
  };
  return { call, settle };
}

let visibility: DocumentVisibilityState;
const setVisibility = (state: DocumentVisibilityState) => {
  visibility = state;
  document.dispatchEvent(new Event('visibilitychange'));
};
const cleanups: (() => void)[] = [];

beforeEach(() => {
  vi.useFakeTimers();
  visibility = 'visible';
  vi.spyOn(document, 'visibilityState', 'get').mockImplementation(() => visibility);
});
afterEach(() => {
  while (cleanups.length > 0) cleanups.pop()!();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

function start(payment: DonationPayment | null = PAYMENT, marks: OrderMarks = NONE, canConfirm = true) {
  const confirm = deferred<[DonationPayment]>();
  const check = deferred<[]>();
  const onMarks = vi.fn<(marks: OrderMarks) => void>();
  const onPaymentDiscard = vi.fn();
  const onCompleted = vi.fn<(order: DonationOrder) => void>();
  const session = createConfirmSession({ payment, marks, canConfirm, confirm: confirm.call, check: check.call, onMarks, onPaymentDiscard, onCompleted });
  const stop = session.subscribe(() => undefined);
  cleanups.push(stop);
  return { session, confirm, check, onMarks, onPaymentDiscard, onCompleted, stop, view: (): ConfirmView => session.getView() };
}
/** 202를 받아 처리 중이 된 화면. */
async function processing() {
  const s = start();
  await s.confirm.settle('APPROVING');
  return s;
}
const wait = (ms: number) => vi.advanceTimersByTimeAsync(ms);

describe('완료 알림 (FE-D227)', () => {
  it('승인 응답이 COMPLETED면 화면을 바꾼 뒤 그 주문을 한 번 알린다', async () => {
    const s = start();
    s.onCompleted.mockImplementation(() => expect(s.view()).toEqual({ kind: 'order', order: order('COMPLETED'), mismatch: false }));
    await s.confirm.settle('COMPLETED');
    expect(s.onCompleted.mock.calls).toEqual([[order('COMPLETED')]]);
    expect(s.view()).toEqual({ kind: 'order', order: order('COMPLETED'), mismatch: false });
    expect(s.check.call).not.toHaveBeenCalled();
  });

  it('처리 중에는 알리지 않고, 조회로 COMPLETED를 확인하면 알린다', async () => {
    const s = await processing();
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('UNKNOWN');
    expect(s.onCompleted).not.toHaveBeenCalled();
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('COMPLETED');
    expect(s.onCompleted).toHaveBeenCalledTimes(1);
  });

  it.each(['PENDING', 'FAILED', 'CANCELED', 'EXPIRED', 'REFUNDED'] as const)('%s는 알리지 않는다', async (status) => {
    const s = start(null);
    await s.check.settle(status);
    expect(s.onCompleted).not.toHaveBeenCalled();
  });

  it('결과를 알 수 없거나 화면을 떠난 뒤의 응답은 알리지 않는다', async () => {
    const unknown = start();
    await unknown.confirm.settle(TIMEOUT);
    expect(unknown.onCompleted).not.toHaveBeenCalled();
    const left = start();
    left.stop();
    await left.confirm.settle('COMPLETED');
    expect(left.onCompleted).not.toHaveBeenCalled();
  });
});

describe('승인 요청 (FE-D215)', () => {
  it('구독하면 한 번 승인하고, 다시 구독해도(StrictMode) 더 보내지 않는다. 완료면 끝이다', async () => {
    const s = start();
    s.stop();
    cleanups.push(s.session.subscribe(() => undefined));
    expect(s.view()).toEqual({ kind: 'confirming' });
    expect(s.confirm.call.mock.calls).toEqual([[{ paymentKey: 'pk_1', amount: 5000 }]]);
    await s.confirm.settle('COMPLETED');
    expect(s.view()).toEqual({ kind: 'order', order: order('COMPLETED'), mismatch: false });
    expect(s.onPaymentDiscard).toHaveBeenCalled();
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).not.toHaveBeenCalled();
  });

  it.each<DonationOrderStatus>(['FAILED', 'EXPIRED', 'CANCELED', 'REFUNDED'])('거절되면 주문을 조회해 실제 상태(%s)를 보인다', async (status) => {
    const s = start();
    await s.confirm.settle(http(409, status === 'FAILED' ? 'DONATION_PAYMENT_REJECTED' : 'DONATION_ORDER_NOT_CONFIRMABLE'));
    expect(s.view()).toEqual({ kind: 'checking' });
    await s.check.settle(status);
    expect(s.view()).toEqual({ kind: 'order', order: order(status), mismatch: false });
  });

  it('승인할 수 없는 빌드면 값을 버리고 조회만 하며, 재승인을 불러도 보내지 않는다 (FE-D222)', async () => {
    const s = start(PAYMENT, NONE, false);
    expect(s.onPaymentDiscard).toHaveBeenCalledOnce();
    await s.check.settle(TIMEOUT);
    expect(s.view()).toEqual({ kind: 'unchecked', signedOut: false, mismatch: false });
    s.session.recheck();
    await s.check.settle('PENDING');
    expect(s.view()).toEqual({ kind: 'unpaid' });
    s.session.confirm();
    expect(s.confirm.call).not.toHaveBeenCalled();
  });

  it('승인할 수 없는 빌드여도 처리 중이면 최종 상태까지 조회한다 (FE-D222)', async () => {
    const s = start(PAYMENT, NONE, false);
    await s.check.settle('UNKNOWN');
    expect(s.view()).toMatchObject({ kind: 'processing', auto: true });
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('COMPLETED');
    expect(s.view()).toEqual({ kind: 'order', order: order('COMPLETED'), mismatch: false });
    expect(s.confirm.call).not.toHaveBeenCalled();
  });

  it('없는 주문이면 조회하지 않고 끝낸다', async () => {
    const s = start();
    await s.confirm.settle(http(404, 'DONATION_ORDER_NOT_FOUND'));
    expect(s.view()).toEqual({ kind: 'notFound' });
    expect(s.check.call).not.toHaveBeenCalled();
  });

  it.each([
    ['타임아웃', TIMEOUT],
    ['네트워크 오류', NETWORK],
    ['서버 오류', http(500, 'COMMON_INTERNAL_ERROR')],
    ['인증 갱신 성공 뒤 미전송', fail({ kind: 'session-renewed' })],
  ])('%s면 주문을 조회하고, PENDING이면 사용자가 누를 때만 같은 값으로 한 번 다시 승인한다', async (_, error) => {
    const s = start();
    await s.confirm.settle(error);
    expect(s.view()).toEqual({ kind: 'checking' });
    await s.check.settle('PENDING');
    expect(s.view()).toEqual({ kind: 'unconfirmed' });
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.confirm.call).toHaveBeenCalledTimes(1);

    s.session.confirm();
    s.session.confirm();
    expect(s.confirm.call.mock.calls).toEqual([[{ paymentKey: 'pk_1', amount: 5000 }], [{ paymentKey: 'pk_1', amount: 5000 }]]);
    expect(s.view()).toEqual({ kind: 'confirming' });
    await s.confirm.settle('COMPLETED');
    expect(s.view()).toMatchObject({ kind: 'order', order: { status: 'COMPLETED' } });
  });

  it('결과 불명 뒤 조회도 실패하면 결제 실패가 아니라 확인 실패다. 자동으로 반복하지 않고 다시 확인할 수 있다', async () => {
    const s = start();
    await s.confirm.settle(TIMEOUT);
    await s.check.settle(NETWORK);
    expect(s.view()).toEqual({ kind: 'unchecked', signedOut: false, mismatch: false });
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(1);
    s.session.recheck();
    s.session.recheck();
    expect(s.check.call).toHaveBeenCalledTimes(2);
    await s.check.settle('COMPLETED');
    expect(s.view()).toMatchObject({ kind: 'order' });
  });

  it('인증 갱신이 최종 실패하면 결과 불명과 달리 주문을 자동으로 조회하지 않는다', async () => {
    const s = start();
    await s.confirm.settle(SIGNED_OUT);
    expect(s.view()).toEqual({ kind: 'unchecked', signedOut: true, mismatch: false });
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).not.toHaveBeenCalled();
    expect(s.confirm.call).toHaveBeenCalledTimes(1);
  });

  it('화면을 떠난 뒤의 승인 결과는 버린다', async () => {
    const s = start();
    s.stop();
    await s.confirm.settle('APPROVING');
    expect(s.onMarks).not.toHaveBeenCalled();
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).not.toHaveBeenCalled();
  });
});

describe('처리 중 조회 (FE-D216)', () => {
  it('202면 표시를 남기고 5초 간격으로 겹치지 않게 조회하다가 최종 상태에서 멈추고 표시를 지운다', async () => {
    const s = await processing();
    expect(s.onMarks.mock.calls).toEqual([[ACCEPTED]]);
    expect(s.onPaymentDiscard).toHaveBeenCalled();
    expect(s.view()).toEqual({ kind: 'processing', auto: true, busy: false, mismatch: false });
    await wait(CHECK_INTERVAL_MS - 1);
    expect(s.check.call).not.toHaveBeenCalled();
    await wait(1);
    expect(s.check.call).toHaveBeenCalledTimes(1);
    await wait(CHECK_INTERVAL_MS * 3); // 응답이 없으면 더 보내지 않는다
    expect(s.check.call).toHaveBeenCalledTimes(1);
    await s.check.settle('UNKNOWN');
    await wait(CHECK_INTERVAL_MS);
    expect(s.check.call).toHaveBeenCalledTimes(2);
    await s.check.settle('COMPLETED');
    expect(s.view()).toEqual({ kind: 'order', order: order('COMPLETED'), mismatch: false });
    expect(s.onMarks.mock.calls).toEqual([[ACCEPTED], [NONE]]);
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(2);
  });

  it('3분이 지나면 자동 조회만 멈춘다. 그 뒤에는 다시 확인마다 한 번 조회하고 자동 조회를 다시 시작하지 않는다', async () => {
    const s = await processing();
    const began = Date.now();
    while (Date.now() - began < AUTO_CHECK_LIMIT_MS - CHECK_INTERVAL_MS) {
      await wait(CHECK_INTERVAL_MS);
      await s.check.settle('UNKNOWN');
    }
    await wait(CHECK_INTERVAL_MS);
    expect(s.view()).toEqual({ kind: 'processing', auto: false, busy: false, mismatch: false });
    const calls = s.check.call.mock.calls.length;
    await wait(AUTO_CHECK_LIMIT_MS);
    setVisibility('hidden');
    setVisibility('visible');
    expect(s.check.call).toHaveBeenCalledTimes(calls);

    s.session.recheck();
    s.session.recheck();
    expect(s.check.call).toHaveBeenCalledTimes(calls + 1);
    expect(s.view()).toMatchObject({ kind: 'processing', auto: false, busy: true });
    await s.check.settle('UNKNOWN');
    expect(s.view()).toMatchObject({ kind: 'processing', auto: false, busy: false });
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(calls + 1);
  });

  it('일시적인 실패에도 처리 중을 유지하며 계속 조회하고, 3분은 처음부터 잰다', async () => {
    const s = await processing();
    const began = Date.now();
    while (Date.now() - began < AUTO_CHECK_LIMIT_MS - CHECK_INTERVAL_MS) {
      await wait(CHECK_INTERVAL_MS);
      await s.check.settle(http(503, 'X'));
      expect(s.view()).toEqual({ kind: 'processing', auto: true, busy: false, mismatch: false });
    }
    await wait(CHECK_INTERVAL_MS);
    expect(s.view()).toMatchObject({ kind: 'processing', auto: false });
  });

  it('탭이 숨으면 멈추고 보이면 바로 한 번 조회한다. 숨은 시간도 3분에 들어간다', async () => {
    const s = await processing();
    await wait(1_000);
    setVisibility('hidden');
    await wait(60_000);
    expect(s.check.call).not.toHaveBeenCalled();
    setVisibility('visible');
    expect(s.check.call).toHaveBeenCalledTimes(1);
    await s.check.settle('UNKNOWN');
    await wait(CHECK_INTERVAL_MS);
    expect(s.check.call).toHaveBeenCalledTimes(2);
    setVisibility('hidden');
    setVisibility('visible'); // 조회 중이면 겹치지 않는다
    expect(s.check.call).toHaveBeenCalledTimes(2);
    await s.check.settle('UNKNOWN');

    setVisibility('hidden');
    await wait(AUTO_CHECK_LIMIT_MS);
    setVisibility('visible');
    expect(s.check.call).toHaveBeenCalledTimes(3); // 3분이 지났어도 돌아오면 한 번
    await s.check.settle('UNKNOWN');
    expect(s.view()).toMatchObject({ kind: 'processing', auto: false });
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(3);
  });

  it('마지막 조회를 기다리는 동안 숨어 3분이 지나도, 다시 보이면 한 번 조회하고 끝낸다', async () => {
    const s = await processing();
    const began = Date.now();
    while (Date.now() - began < AUTO_CHECK_LIMIT_MS - CHECK_INTERVAL_MS) {
      await wait(CHECK_INTERVAL_MS);
      await s.check.settle('UNKNOWN');
    }
    const calls = s.check.call.mock.calls.length;
    setVisibility('hidden');
    await wait(CHECK_INTERVAL_MS * 2);
    setVisibility('visible');
    expect(s.check.call).toHaveBeenCalledTimes(calls + 1);
    await s.check.settle('UNKNOWN');
    expect(s.view()).toMatchObject({ kind: 'processing', auto: false });
  });

  it('숨은 동안 도착한 응답은 반영하고, 다음 조회는 다시 보일 때 한다', async () => {
    const s = await processing();
    await wait(CHECK_INTERVAL_MS);
    setVisibility('hidden');
    await s.check.settle('UNKNOWN');
    await wait(CHECK_INTERVAL_MS * 2);
    expect(s.check.call).toHaveBeenCalledTimes(1);
    setVisibility('visible');
    expect(s.check.call).toHaveBeenCalledTimes(2);
  });

  it('404면 멈추고 주문이 없다고 한다', async () => {
    const s = await processing();
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle(http(404, 'DONATION_ORDER_NOT_FOUND'));
    expect(s.view()).toEqual({ kind: 'notFound' });
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(1);
  });

  it.each([
    ['로그인 만료', SIGNED_OUT],
    ['형식이 틀린 응답', fail({ kind: 'invalid-response', status: 200 })],
  ])('%s면 처리 중을 유지한 채 자동 조회를 멈춘다', async (_, error) => {
    const s = await processing();
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle(error);
    expect(s.view()).toEqual({ kind: 'processing', auto: false, busy: false, mismatch: false });
    setVisibility('hidden');
    setVisibility('visible');
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(1);
  });

  it('화면을 떠나면 예약한 조회를 하지 않고, 진행 중이던 조회의 결과도 버린다', async () => {
    const s = await processing();
    await wait(CHECK_INTERVAL_MS);
    s.stop();
    await s.check.settle('COMPLETED');
    expect(s.onMarks.mock.calls).toEqual([[ACCEPTED]]);
    setVisibility('visible');
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(1);
  });

  it('202 뒤의 조회가 PENDING이어도 처리 중을 유지하고 다시 승인하지 않는다', async () => {
    const s = await processing();
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('PENDING');
    expect(s.view()).toEqual({ kind: 'processing', auto: true, busy: false, mismatch: false });
    s.session.confirm();
    expect(s.confirm.call).toHaveBeenCalledTimes(1);
  });

  it('202를 받은 주문을 새로고침하면 승인하지 않고 조회하며, PENDING이어도 처리 중이다. 최종 상태에서 표시를 지운다', async () => {
    const s = start(null, ACCEPTED);
    expect(s.confirm.call).not.toHaveBeenCalled();
    await s.check.settle('PENDING');
    expect(s.view()).toEqual({ kind: 'processing', auto: true, busy: false, mismatch: false });
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('FAILED');
    expect(s.view()).toMatchObject({ kind: 'order', order: { status: 'FAILED' } });
    expect(s.onMarks.mock.calls).toEqual([[NONE]]);
  });
});

describe('paymentKey 없이 들어옴 (FE-D217)', () => {
  it('승인하지 않고 조회하며, PENDING이면 이어서 결제할 수 있다', async () => {
    const s = start(null);
    expect(s.confirm.call).not.toHaveBeenCalled();
    await s.check.settle('PENDING');
    expect(s.view()).toEqual({ kind: 'unpaid' });
  });

  it('이어서 결제하거나 취소하는 동안 상태가 바뀐 주문을 받으면 실제 상태를 보이고, 처리 중이면 조회한다', async () => {
    const s = start(null);
    await s.check.settle('PENDING');
    s.session.applyOrder(order('APPROVING'));
    expect(s.view()).toMatchObject({ kind: 'processing', auto: true });
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('COMPLETED');
    expect(s.view()).toMatchObject({ kind: 'order', order: { status: 'COMPLETED' } });
  });

  it('화면을 떠난 뒤 도착한 이어서 결제하기·취소의 주문은 버리고 조회를 예약하지 않는다', async () => {
    const s = start(null);
    await s.check.settle('PENDING');
    s.stop();
    s.session.applyOrder(order('APPROVING'));
    await wait(AUTO_CHECK_LIMIT_MS);
    expect(s.check.call).toHaveBeenCalledTimes(1);
  });
});

describe('결제 정보 불일치 (FE-D218)', () => {
  it.each([MISMATCH, ACCEPTED, BOTH])('표시(%j)가 승인을 막으면 받은 paymentKey를 바로 버린다', (marks) => {
    const s = start(PAYMENT, marks);
    expect(s.confirm.call).not.toHaveBeenCalled();
    expect(s.onPaymentDiscard).toHaveBeenCalledTimes(1);
  });

  it('주문을 확인하지 못해도 불일치를 함께 알린다', async () => {
    const s = start(null, MISMATCH);
    await s.check.settle(NETWORK);
    expect(s.view()).toEqual({ kind: 'unchecked', signedOut: false, mismatch: true });
  });

  it('주소의 값이 맞지 않으면 승인하지 않고, PENDING이어도 결제할 수 있는 화면이 되지 않는다', async () => {
    const s = start(null, MISMATCH);
    expect(s.confirm.call).not.toHaveBeenCalled();
    await s.check.settle('PENDING');
    expect(s.view()).toEqual({ kind: 'order', order: order('PENDING'), mismatch: true });
  });

  it.each(['DONATION_AMOUNT_MISMATCH', 'DONATION_PAYMENT_KEY_MISMATCH'])('서버가 %s로 거부하면 값을 버리고 실제 상태만 보인다', async (code) => {
    const s = start();
    await s.confirm.settle(http(409, code));
    expect(s.onPaymentDiscard).toHaveBeenCalled();
    expect(s.onMarks.mock.calls).toEqual([[MISMATCH]]);
    await s.check.settle('PENDING');
    expect(s.view()).toMatchObject({ kind: 'order', order: { status: 'PENDING' }, mismatch: true });
    s.session.confirm();
    expect(s.confirm.call).toHaveBeenCalledTimes(1);
  });

  it('새로고침해도 유지하고, 처리 중이면 조회하며, 최종 상태에서도 표시를 지우지 않는다', async () => {
    const s = start(null, MISMATCH);
    await s.check.settle('UNKNOWN');
    expect(s.view()).toEqual({ kind: 'processing', auto: true, busy: false, mismatch: true });
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('COMPLETED');
    expect(s.view()).toEqual({ kind: 'order', order: order('COMPLETED'), mismatch: true });
    expect(s.onMarks).not.toHaveBeenCalled();
  });

  it('202를 받은 주문이면 불일치를 알리면서도 PENDING을 처리 중으로 조회하고, 최종 상태에서 202 표시만 지운다', async () => {
    const s = start(null, BOTH);
    await s.check.settle('PENDING');
    expect(s.view()).toEqual({ kind: 'processing', auto: true, busy: false, mismatch: true });
    expect(s.onMarks).not.toHaveBeenCalled();
    await wait(CHECK_INTERVAL_MS);
    await s.check.settle('FAILED');
    expect(s.view()).toEqual({ kind: 'order', order: order('FAILED'), mismatch: true });
    expect(s.onMarks.mock.calls).toEqual([[MISMATCH]]);
    expect(s.confirm.call).not.toHaveBeenCalled();
  });
});
