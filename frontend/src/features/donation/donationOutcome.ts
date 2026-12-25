import { isApiError } from '../../shared/api/apiError';
import { AUTH_CSRF_INVALID, AUTH_SESSION_STORE_UNAVAILABLE, AUTH_UNAUTHENTICATED, MEMBER_EXPECTED_MEMBER_MISMATCH } from '../../shared/api/authErrorCodes';
import { isSameOrderId, type DonationOrderStatus } from './donationApi';

/**
 * 주문 상태에 따라 화면이 할 수 있는 일.
 * - payable: 이 주문으로 결제할 수 있다
 * - ended: 결제되지 않고 끝났다. 새 주문으로 다시 후원하도록 안내한다
 * - settled: 결제가 진행 중이거나 이미 처리됐거나 결과를 모른다. 이중 결제가 될 수 있어 다시 결제하도록 유도하지 않는다
 */
export type OrderPhase = 'payable' | 'ended' | 'settled';

const PHASES = {
  PENDING: 'payable',
  FAILED: 'ended',
  CANCELED: 'ended',
  EXPIRED: 'ended',
  APPROVING: 'settled',
  COMPLETED: 'settled',
  UNKNOWN: 'settled',
  REFUNDED: 'settled',
} as const satisfies Record<DonationOrderStatus, OrderPhase>;
export const orderPhase = (status: DonationOrderStatus): OrderPhase => PHASES[status];

/** 결제되지 않고 끝난(ended) 주문 상태. */
export type EndedOrderStatus = { [S in DonationOrderStatus]: (typeof PHASES)[S] extends 'ended' ? S : never }[DonationOrderStatus];
export const isEndedStatus = (status: DonationOrderStatus): status is EndedOrderStatus => orderPhase(status) === 'ended';

/**
 * 주문 API 실패의 뜻. unknown은 서버가 처리했는지 알 수 없는 것이고(같은 clientRequestId로만 다시 보낸다, FE-D208),
 * canceled는 인증 세대가 바뀌어 응답을 버린 것이다. 나머지는 처리되지 않았음이 확정된 거부다.
 */
export type OrderFailure =
  | 'unknown'
  | 'notSaved'
  | 'cookieBlocked'
  | 'renewed'
  | 'invalid'
  | 'forbidden'
  | 'broadcastGone'
  | 'orderNotFound'
  | 'memberMismatch'
  | 'requestIdConflict'
  | 'notLive'
  | 'self'
  | 'recipientUnavailable'
  | 'notCancelable'
  | 'tooMany'
  | 'canceled';

/** Backend 계약(DN-D024)이 상태를 바꾸지 않았음을 보장하는 응답 전부다. */
const REFUSALS: Readonly<Record<string, OrderFailure>> = {
  '400 COMMON_INVALID_INPUT': 'invalid',
  '400 COMMON_BAD_REQUEST': 'notSaved',
  [`401 ${AUTH_UNAUTHENTICATED}`]: 'notSaved',
  [`403 ${AUTH_CSRF_INVALID}`]: 'notSaved',
  '403 AUTH_ACCESS_DENIED': 'forbidden',
  '404 BROADCAST_NOT_FOUND': 'broadcastGone',
  '404 DONATION_ORDER_NOT_FOUND': 'orderNotFound',
  [`409 ${MEMBER_EXPECTED_MEMBER_MISMATCH}`]: 'memberMismatch',
  '409 DONATION_REQUEST_ID_CONFLICT': 'requestIdConflict',
  '409 DONATION_BROADCAST_NOT_LIVE': 'notLive',
  '409 DONATION_SELF_NOT_ALLOWED': 'self',
  '409 DONATION_RECIPIENT_UNAVAILABLE': 'recipientUnavailable',
  '409 DONATION_ORDER_NOT_CANCELABLE': 'notCancelable',
  '429 COMMON_TOO_MANY_REQUESTS': 'tooMany',
  '503 COMMON_RATE_LIMIT_UNAVAILABLE': 'notSaved',
  [`503 ${AUTH_SESSION_STORE_UNAVAILABLE}`]: 'notSaved',
};

/** 주문 생성·조회·포기 실패를 나눈다. 계약에 없는 응답은 결과 불명이다. */
export function classifyOrderFailure(error: unknown): OrderFailure {
  if (!isApiError(error)) return 'unknown';
  const { failure, beforeSend } = error;
  if (failure.kind === 'canceled') return 'canceled';
  if (failure.kind === 'session-renewed') return 'renewed';
  if (failure.kind === 'csrf-unavailable') return 'cookieBlocked';
  if (beforeSend) return 'notSaved';
  if (failure.kind !== 'http') return 'unknown';
  return REFUSALS[`${failure.status} ${failure.problem?.code ?? ''}`] ?? 'unknown';
}

/**
 * 승인 요청 실패의 뜻(DN-D026).
 * - mismatch: 금액이나 paymentKey가 주문과 다르다. 형식이 틀렸다는 응답도 같게 다룬다(FE-D218)
 * - refused: 거절된 결제이거나 승인할 수 없는 상태다. 주문을 조회해야 무엇인지 안다
 * - signedOut: 인증 갱신이 최종 실패했다. 결과 불명이 아니다(FE-D215 (4))
 * - unknown: 처리됐는지 알 수 없거나 처리되지 않았다. 어느 쪽이든 주문을 조회해 확인한다
 */
export type ConfirmFailure = 'mismatch' | 'refused' | 'notFound' | 'signedOut' | 'canceled' | 'unknown';

const CONFIRM_REFUSALS: Readonly<Record<string, ConfirmFailure>> = {
  '400 COMMON_INVALID_INPUT': 'mismatch',
  '400 COMMON_BAD_REQUEST': 'mismatch',
  '409 DONATION_AMOUNT_MISMATCH': 'mismatch',
  '409 DONATION_PAYMENT_KEY_MISMATCH': 'mismatch',
  '409 DONATION_PAYMENT_REJECTED': 'refused',
  '409 DONATION_ORDER_NOT_CONFIRMABLE': 'refused',
  '404 DONATION_ORDER_NOT_FOUND': 'notFound',
};

export function classifyConfirmFailure(error: unknown): ConfirmFailure {
  if (!isApiError(error)) return 'unknown';
  const { failure } = error;
  if (failure.kind === 'canceled') return 'canceled';
  if (failure.kind !== 'http') return 'unknown';
  if (failure.status === 401) return 'signedOut';
  return CONFIRM_REFUSALS[`${failure.status} ${failure.problem?.code ?? ''}`] ?? 'unknown';
}

/** 주문 조회 실패의 뜻(FE-D216 (3)·(4)). transient만 자동 조회를 계속할 수 있다. */
export type CheckFailure = 'transient' | 'notFound' | 'signedOut' | 'canceled' | 'other';

export function classifyCheckFailure(error: unknown): CheckFailure {
  if (!isApiError(error)) return 'other';
  const { failure } = error;
  if (failure.kind === 'canceled') return 'canceled';
  if (failure.kind === 'network' || failure.kind === 'timeout') return 'transient';
  if (failure.kind !== 'http') return 'other';
  if (failure.status >= 500) return 'transient';
  if (failure.status === 401) return 'signedOut';
  return failure.status === 404 && failure.problem?.code === 'DONATION_ORDER_NOT_FOUND' ? 'notFound' : 'other';
}

/** Toss가 준 주문 ID가 이 화면의 주문과 다른지(FE-D210). 빈 주문 ID는 없는 것으로 본다. */
export function isOrderMismatch(orderId: string, tossOrderIds: readonly string[]): boolean {
  return tossOrderIds.some((id) => id !== '' && !isSameOrderId(id, orderId));
}

/** SDK 오류에서 판정에 쓰는 값만 읽는다. message는 화면에도 로그에도 쓰지 않는다. */
export function readPaymentError(error: unknown): { code: string | null; orderIds: string[] } {
  if (typeof error !== 'object' || error === null) return { code: null, orderIds: [] };
  const { code, orderId } = error as { code?: unknown; orderId?: unknown };
  return { code: typeof code === 'string' ? code : null, orderIds: typeof orderId === 'string' ? [orderId] : [] };
}
