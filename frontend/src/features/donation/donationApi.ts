import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiSchema } from '../../shared/api/contract';
import { instantText, isPositiveId } from '../../shared/api/responseGuards';

/** 후원 주문(DonationOrderResponse, DN-D024). 결제 가능 시간이 지난 PENDING은 서버가 EXPIRED로 준다. */
export type DonationOrder = ApiSchema<'DonationOrderResponse'>;
export type DonationOrderStatus = DonationOrder['status'];
export type DonationOrderRequest = ApiSchema<'DonationOrderCreateRequest'>;
export type DonationPayment = ApiSchema<'DonationConfirmRequest'>;

const STATUSES: ReadonlySet<unknown> = new Set<DonationOrderStatus>([
  'PENDING',
  'APPROVING',
  'COMPLETED',
  'FAILED',
  'CANCELED',
  'EXPIRED',
  'UNKNOWN',
  'REFUNDED',
]);
const isStatus = (value: unknown): value is DonationOrderStatus => STATUSES.has(value);

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** 주소에서 온 주문 ID가 UUID 표준 표기인지. 아니면 요청하지 않는다. */
export const isDonationOrderId = (value: string): boolean => UUID.test(value);
/** 같은 주문 ID인지. UUID는 대소문자를 구분하지 않는다. */
export const isSameOrderId = (a: string, b: string): boolean => a.toLowerCase() === b.toLowerCase();

/** 주문 응답 검사. 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다. */
function parseOrder(data: unknown): DonationOrder {
  if (typeof data !== 'object' || data === null) throw new Error('주문 응답 형식 오류');
  const { orderId, broadcastId, amount, message, status, expiresAt, createdAt } = data as Record<string, unknown>;
  if (typeof orderId !== 'string' || !isDonationOrderId(orderId)) throw new Error('주문 ID 형식 오류');
  if (!isPositiveId(broadcastId) || !isPositiveId(amount)) throw new Error('주문 숫자 형식 오류');
  if (message !== null && typeof message !== 'string') throw new Error('주문 메시지 형식 오류');
  if (!isStatus(status)) throw new Error('주문 상태 형식 오류');
  return {
    orderId,
    broadcastId,
    amount,
    message,
    status,
    expiresAt: instantText(expiresAt, 'expiresAt'),
    createdAt: instantText(createdAt, 'createdAt'),
  };
}

function parseOwn(data: unknown, status: number, orderId: string): DonationOrder {
  if (status !== 200) throw new Error('주문 응답 상태 오류');
  const order = parseOrder(data);
  if (!isSameOrderId(order.orderId, orderId)) throw new Error('다른 주문의 응답');
  return order;
}

/**
 * 후원 주문 생성(DN-D023). 새 주문은 201, 같은 clientRequestId의 기존 주문은 200이다. 기존 주문은 PENDING이 아닐 수 있으므로
 * 호출자가 상태를 본다. 결제창에 넘길 금액이므로 요청과 다른 방송·금액의 응답은 받지 않는다.
 */
export function createDonationOrder(client: ApiClient, request: DonationOrderRequest): Promise<DonationOrder> {
  return client.request({ method: 'post', path: '/v1/donations/orders', authScope: 'session', data: request }, (data, status) => {
    if (status !== 201 && status !== 200) throw new Error('주문 생성 응답 상태 오류');
    const order = parseOrder(data);
    if (order.broadcastId !== request.broadcastId || order.amount !== request.amount) throw new Error('요청과 다른 주문');
    return order;
  });
}

/** 본인 주문 조회(DN-D024). 조회 시점의 만료가 반영된 상태를 받는다. */
export function fetchDonationOrder(client: ApiClient, orderId: string): Promise<DonationOrder> {
  return client.request({ method: 'get', path: `/v1/donations/orders/${orderId}`, authScope: 'session' }, (data, status) =>
    parseOwn(data, status, orderId),
  );
}

/** 결제 포기 보고(DN-D024). 이미 취소된 주문도 200이다. */
export function cancelDonationOrder(client: ApiClient, orderId: string): Promise<DonationOrder> {
  return client.request({ method: 'post', path: `/v1/donations/orders/${orderId}/cancel`, authScope: 'session' }, (data, status) => {
    const order = parseOwn(data, status, orderId);
    if (order.status !== 'CANCELED') throw new Error('취소되지 않은 주문의 응답');
    return order;
  });
}

/** 승인 요청 타임아웃(FE-D215 (2)). 공통 Client의 최댓값이고, 서버가 Toss를 기다리는 시간(DN-D018)보다 짧을 수 있다. */
const CONFIRM_TIMEOUT_MS = 60_000;

/** 결제 승인(DN-D026). 200은 완료, 202는 처리 중이다. 상태가 이 짝과 다르면 결과를 믿지 않는다. */
export function confirmDonationOrder(client: ApiClient, orderId: string, payment: DonationPayment): Promise<DonationOrder> {
  return client.request(
    { method: 'post', path: `/v1/donations/orders/${orderId}/confirm`, authScope: 'session', timeoutMs: CONFIRM_TIMEOUT_MS, data: payment },
    (data, status) => {
      const order = parseOrder(data);
      if (!isSameOrderId(order.orderId, orderId)) throw new Error('다른 주문의 응답');
      const completed = status === 200 && order.status === 'COMPLETED';
      const processing = status === 202 && (order.status === 'APPROVING' || order.status === 'UNKNOWN');
      if (!completed && !processing) throw new Error('승인 응답 상태 오류');
      return order;
    },
  );
}
