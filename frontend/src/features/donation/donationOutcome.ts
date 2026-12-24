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

/** 자동으로 포기 보고하는 Toss 오류 코드 전부다(FE-D210). 정책 결정 없이 늘리지 않는다. */
const REPORTED_CODES: ReadonlySet<string> = new Set(['PAY_PROCESS_CANCELED', 'PAY_PROCESS_ABORTED', 'REJECT_CARD_COMPANY']);

/**
 * 결제 실패를 받았을 때 할 일. report는 자동 포기 보고, ask는 보고하지 않고 사용자가 고르게 하는 것, mismatch는 Toss가 준 주문 ID가
 * 이 화면의 주문과 달라 보고하지 않는 것이다. 빈 주문 ID는 없는 것으로 본다.
 */
export type FailReport = 'report' | 'ask' | 'mismatch';

export function decideFailReport(code: string | null, orderId: string, tossOrderIds: readonly string[]): FailReport {
  if (tossOrderIds.some((id) => id !== '' && !isSameOrderId(id, orderId))) return 'mismatch';
  return code !== null && REPORTED_CODES.has(code) ? 'report' : 'ask';
}

/** SDK 오류에서 판정에 쓰는 값만 읽는다. message는 화면에도 로그에도 쓰지 않는다. */
export function readPaymentError(error: unknown): { code: string | null; orderIds: string[] } {
  if (typeof error !== 'object' || error === null) return { code: null, orderIds: [] };
  const { code, orderId } = error as { code?: unknown; orderId?: unknown };
  return { code: typeof code === 'string' ? code : null, orderIds: typeof orderId === 'string' ? [orderId] : [] };
}
