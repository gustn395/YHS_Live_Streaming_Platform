import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApiClient, type ApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { server } from '../../test/msw/server';
import { cancelDonationOrder, confirmDonationOrder, createDonationOrder, fetchDonationOrder, isDonationOrderId } from './donationApi';

// FE-T115 (1): 주문 REST 계약(DN-D024)과 응답 검사. 응답은 Backend 계약을 옮긴 테스트 값이다.
const ORDER_ID = '7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f';
const KEY = '0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b';
const order = (over: Record<string, unknown> = {}) => ({
  orderId: ORDER_ID,
  broadcastId: 5,
  amount: 5000,
  message: '응원해요',
  status: 'PENDING',
  expiresAt: '2026-12-24T01:30:00.123456Z',
  createdAt: '2026-12-24T01:00:00.123456Z',
  ...over,
});
const REQUEST = { broadcastId: 5, amount: 5000, message: '응원해요', clientRequestId: KEY, expectedMemberId: 7 };

let client: ApiClient;
beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t; path=/';
  client = createApiClient();
  client.attachAuthBridge(createFakeAuthBridge().bridge);
});
const failureKind = (promise: Promise<unknown>) =>
  promise.then(
    () => 'success',
    (e: unknown) => (isApiError(e) ? e.failure.kind : 'other'),
  );

describe('createDonationOrder', () => {
  it.each([201, 200])('본문 그대로 session 범위로 보내고 %d의 주문을 돌려준다', async (status) => {
    let body: unknown;
    server.use(
      http.post('*/api/v1/donations/orders', async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(order(), { status });
      }),
    );
    const request = vi.spyOn(client, 'request');
    expect(await createDonationOrder(client, REQUEST)).toEqual(order());
    expect(body).toEqual(REQUEST);
    expect(request.mock.calls[0]![0].authScope).toBe('session');
  });

  it.each([
    ['다른 방송', { broadcastId: 6 }],
    ['다른 금액', { amount: 6000 }],
    ['UUID가 아닌 주문 ID', { orderId: '1' }],
    ['모르는 상태', { status: 'RECONCILING' }],
    ['시각 형식 오류', { expiresAt: '내일' }],
    ['문자열이 아닌 메시지', { message: 3 }],
  ])('%s의 응답은 invalid-response다', async (_, over) => {
    server.use(http.post('*/api/v1/donations/orders', () => HttpResponse.json(order(over), { status: 201 })));
    expect(await failureKind(createDonationOrder(client, REQUEST))).toBe('invalid-response');
  });
});

describe('fetchDonationOrder·cancelDonationOrder', () => {
  it('주문을 조회하고 취소한다', async () => {
    server.use(
      http.get(`*/api/v1/donations/orders/${ORDER_ID}`, () => HttpResponse.json(order({ status: 'EXPIRED', message: null }))),
      http.post(`*/api/v1/donations/orders/${ORDER_ID}/cancel`, () => HttpResponse.json(order({ status: 'CANCELED' }))),
    );
    expect(await fetchDonationOrder(client, ORDER_ID)).toEqual(order({ status: 'EXPIRED', message: null }));
    expect((await cancelDonationOrder(client, ORDER_ID)).status).toBe('CANCELED');
  });

  it('다른 주문의 응답과 CANCELED가 아닌 취소 응답은 invalid-response다', async () => {
    server.use(
      http.get(`*/api/v1/donations/orders/${ORDER_ID}`, () => HttpResponse.json(order({ orderId: KEY }))),
      http.post(`*/api/v1/donations/orders/${ORDER_ID}/cancel`, () => HttpResponse.json(order())),
    );
    expect(await failureKind(fetchDonationOrder(client, ORDER_ID))).toBe('invalid-response');
    expect(await failureKind(cancelDonationOrder(client, ORDER_ID))).toBe('invalid-response');
  });
});

it.each([
  [ORDER_ID, true],
  [ORDER_ID.toUpperCase(), true],
  ['1-1-1-1-1', false],
  [`${ORDER_ID}/cancel`, false],
  ['', false],
])('주문 ID %j의 표준 표기 판정은 %s다', (id, expected) => {
  expect(isDonationOrderId(id)).toBe(expected);
});

// FE-T116 (1): 승인 계약(DN-D026 (1))
describe('confirmDonationOrder', () => {
  const PAYMENT = { paymentKey: 'pk_1', amount: 5000 };
  const respond = (status: number, over: Record<string, unknown>) =>
    server.use(http.post(`*/api/v1/donations/orders/${ORDER_ID}/confirm`, () => HttpResponse.json(order(over), { status })));

  it('paymentKey와 금액만 session 범위로 보내고 60초를 기다린다', async () => {
    let body: unknown;
    server.use(
      http.post(`*/api/v1/donations/orders/${ORDER_ID}/confirm`, async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(order({ status: 'COMPLETED' }));
      }),
    );
    const request = vi.spyOn(client, 'request');
    expect(await confirmDonationOrder(client, ORDER_ID, PAYMENT)).toEqual(order({ status: 'COMPLETED' }));
    expect(body).toEqual(PAYMENT);
    expect(request.mock.calls[0]![0]).toMatchObject({ authScope: 'session', timeoutMs: 60_000 });
  });

  it.each(['APPROVING', 'UNKNOWN'])('202의 %s 주문을 돌려준다', async (status) => {
    respond(202, { status });
    expect((await confirmDonationOrder(client, ORDER_ID, PAYMENT)).status).toBe(status);
  });

  it.each([
    [200, 'APPROVING'],
    [200, 'PENDING'],
    [202, 'COMPLETED'],
    [202, 'PENDING'],
    [201, 'COMPLETED'],
  ])('%d와 %s의 조합은 계약에 없어 invalid-response다', async (http, status) => {
    respond(http, { status });
    expect(await failureKind(confirmDonationOrder(client, ORDER_ID, PAYMENT))).toBe('invalid-response');
  });

  it('다른 주문의 응답은 invalid-response다', async () => {
    respond(200, { status: 'COMPLETED', orderId: KEY });
    expect(await failureKind(confirmDonationOrder(client, ORDER_ID, PAYMENT))).toBe('invalid-response');
  });
});
