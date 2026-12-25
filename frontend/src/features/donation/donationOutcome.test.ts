import { describe, expect, it } from 'vitest';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { classifyCheckFailure, classifyConfirmFailure, classifyOrderFailure, isOrderMismatch, orderPhase, readPaymentError } from './donationOutcome';

const http = (status: number, code?: string): ApiFailure => ({ kind: 'http', status, problem: code === undefined ? null : { code, fieldErrors: [] } });

describe('orderPhase', () => {
  it.each([
    ['PENDING', 'payable'],
    ['FAILED', 'ended'],
    ['CANCELED', 'ended'],
    ['EXPIRED', 'ended'],
    ['APPROVING', 'settled'],
    ['COMPLETED', 'settled'],
    ['UNKNOWN', 'settled'],
    ['REFUNDED', 'settled'],
  ] as const)('%s는 %s다. settled에서는 재결제를 유도하지 않는다', (status, phase) => {
    expect(orderPhase(status)).toBe(phase);
  });
});

describe('classifyOrderFailure (DN-D024)', () => {
  it.each<[ApiFailure, string]>([
    [http(400, 'COMMON_INVALID_INPUT'), 'invalid'],
    [http(400, 'COMMON_BAD_REQUEST'), 'notSaved'],
    [http(401, 'AUTH_UNAUTHENTICATED'), 'notSaved'],
    [http(403, 'AUTH_CSRF_INVALID'), 'notSaved'],
    [http(403, 'AUTH_ACCESS_DENIED'), 'forbidden'],
    [http(404, 'BROADCAST_NOT_FOUND'), 'broadcastGone'],
    [http(404, 'DONATION_ORDER_NOT_FOUND'), 'orderNotFound'],
    [http(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH'), 'memberMismatch'],
    [http(409, 'DONATION_REQUEST_ID_CONFLICT'), 'requestIdConflict'],
    [http(409, 'DONATION_BROADCAST_NOT_LIVE'), 'notLive'],
    [http(409, 'DONATION_SELF_NOT_ALLOWED'), 'self'],
    [http(409, 'DONATION_RECIPIENT_UNAVAILABLE'), 'recipientUnavailable'],
    [http(409, 'DONATION_ORDER_NOT_CANCELABLE'), 'notCancelable'],
    [http(429, 'COMMON_TOO_MANY_REQUESTS'), 'tooMany'],
    [http(503, 'COMMON_RATE_LIMIT_UNAVAILABLE'), 'notSaved'],
    [http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), 'notSaved'],
    [{ kind: 'session-renewed' }, 'renewed'],
    [{ kind: 'canceled' }, 'canceled'],
  ])('%j는 %s다', (failure, expected) => {
    expect(classifyOrderFailure(new ApiError(failure))).toBe(expected);
  });

  it.each<[ApiFailure]>([[{ kind: 'timeout' }], [{ kind: 'network' }], [{ kind: 'invalid-response', status: 201 }], [http(500)], [http(502)], [http(409, 'OTHER')]])(
    '계약이 거부를 보장하지 않는 %j는 결과 불명이다',
    (failure) => {
      expect(classifyOrderFailure(new ApiError(failure))).toBe('unknown');
    },
  );

  it('보내기 전 실패는 저장되지 않았고, 그 밖의 예외는 결과 불명이다', () => {
    expect(classifyOrderFailure(new ApiError({ kind: 'timeout' }, { beforeSend: true }))).toBe('notSaved');
    expect(classifyOrderFailure(new ApiError({ kind: 'csrf-unavailable' }, { beforeSend: true }))).toBe('cookieBlocked');
    expect(classifyOrderFailure(new Error('x'))).toBe('unknown');
  });
});

it('Toss 주문 ID가 하나라도 다르면 불일치다. 없거나 빈 값은 불일치가 아니다', () => {
  const PATH = '7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f';
  const OTHER = '0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b';
  for (const ids of [[], [''], [PATH], [PATH.toUpperCase()]]) expect(isOrderMismatch(PATH, ids)).toBe(false);
  for (const ids of [[OTHER], [PATH, OTHER], ['', OTHER]]) expect(isOrderMismatch(PATH, ids)).toBe(true);
});

it('SDK 오류에서 code와 orderId만 읽는다', () => {
  expect(readPaymentError(Object.assign(new Error('x'), { code: 'USER_CANCEL', orderId: 'a' }))).toEqual({ code: 'USER_CANCEL', orderIds: ['a'] });
  expect(readPaymentError({ code: 3 })).toEqual({ code: null, orderIds: [] });
  expect(readPaymentError(null)).toEqual({ code: null, orderIds: [] });
});

describe('classifyConfirmFailure (DN-D026, FE-D215·FE-D218)', () => {
  it.each<[ApiFailure, string]>([
    [http(409, 'DONATION_AMOUNT_MISMATCH'), 'mismatch'],
    [http(409, 'DONATION_PAYMENT_KEY_MISMATCH'), 'mismatch'],
    [http(400, 'COMMON_INVALID_INPUT'), 'mismatch'],
    [http(400, 'COMMON_BAD_REQUEST'), 'mismatch'],
    [http(409, 'DONATION_PAYMENT_REJECTED'), 'refused'],
    [http(409, 'DONATION_ORDER_NOT_CONFIRMABLE'), 'refused'],
    [http(404, 'DONATION_ORDER_NOT_FOUND'), 'notFound'],
    [http(401, 'AUTH_UNAUTHENTICATED'), 'signedOut'],
    [{ kind: 'canceled' }, 'canceled'],
    [{ kind: 'timeout' }, 'unknown'],
    [{ kind: 'network' }, 'unknown'],
    [{ kind: 'invalid-response', status: 200 }, 'unknown'],
    [{ kind: 'session-renewed' }, 'unknown'],
    [{ kind: 'csrf-unavailable' }, 'unknown'],
    [http(403, 'AUTH_CSRF_INVALID'), 'unknown'],
    [http(409, 'NEW_CODE'), 'unknown'],
    [http(404), 'unknown'],
    [http(500), 'unknown'],
    [http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), 'unknown'],
  ])('%j → %s', (failure, expected) => {
    expect(classifyConfirmFailure(new ApiError(failure))).toBe(expected);
  });
  it('ApiError가 아니면 결과 불명이다', () => expect(classifyConfirmFailure(new Error('x'))).toBe('unknown'));
});

describe('classifyCheckFailure (FE-D216 (3)·(4))', () => {
  it.each<[ApiFailure, string]>([
    [{ kind: 'network' }, 'transient'],
    [{ kind: 'timeout' }, 'transient'],
    [http(500), 'transient'],
    [http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), 'transient'],
    [http(404, 'DONATION_ORDER_NOT_FOUND'), 'notFound'],
    [http(401, 'AUTH_UNAUTHENTICATED'), 'signedOut'],
    [{ kind: 'canceled' }, 'canceled'],
    [http(403, 'AUTH_ACCESS_DENIED'), 'other'],
    [http(404), 'other'],
    [{ kind: 'invalid-response', status: 200 }, 'other'],
  ])('%j → %s', (failure, expected) => {
    expect(classifyCheckFailure(new ApiError(failure))).toBe(expected);
  });
});
