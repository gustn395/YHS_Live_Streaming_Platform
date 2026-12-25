import { isDonationOrderId, isSameOrderId } from './donationApi';

/**
 * 결제 성공 Redirect가 주소에 붙인 값의 해석(FE-D215, FE-D218).
 * - payment: 승인을 요청할 수 있다
 * - none: 결제 값이 하나도 없다. 새로고침했거나 주소로 바로 들어왔다
 * - mismatch: 일부만 있거나 중복되거나 형식에 어긋나거나 다른 주문의 값이다
 */
export type PaymentReturn = { kind: 'payment'; paymentKey: string; amount: number } | { kind: 'none' } | { kind: 'mismatch' };

const PAYMENT_KEY_MAX_LENGTH = 200;
/** 서버와 같은 기준(DN-D026 (7)): 비지 않고 200자 이하이며 공백·제어 문자가 없다. */
const isPaymentKey = (value: string) => value !== '' && value.length <= PAYMENT_KEY_MAX_LENGTH && !/[\s\p{Cc}]/u.test(value);

export function readPaymentReturn(orderId: string, query: URLSearchParams): PaymentReturn {
  const ids = query.getAll('orderId');
  const keys = query.getAll('paymentKey');
  const amounts = query.getAll('amount');
  if (ids.length + keys.length + amounts.length === 0) return { kind: 'none' };
  const [id] = ids;
  const [paymentKey] = keys;
  const [amountText] = amounts;
  if (ids.length !== 1 || keys.length !== 1 || amounts.length !== 1 || id === undefined || paymentKey === undefined || amountText === undefined) {
    return { kind: 'mismatch' };
  }
  const amount = /^[1-9]\d*$/.test(amountText) ? Number(amountText) : NaN;
  if (!isSameOrderId(id, orderId) || !isPaymentKey(paymentKey) || !Number.isSafeInteger(amount)) return { kind: 'mismatch' };
  return { kind: 'payment', paymentKey, amount };
}

/**
 * 새로고침(history.state)과 재로그인(orderMarkStore) 뒤에도 남기는 주문 표시. 뜻과 지우는 때가 달라 따로 둔다(FE-D221). paymentKey는 넣지
 * 않는다.
 */
export interface OrderMarks {
  /** 승인 요청에 202를 받았다(FE-D216 (6)). 최종 상태를 확인하면 지운다. */
  accepted: boolean;
  /** 결제 정보가 주문과 다르다(FE-D218 (3)). 지우지 않는다. */
  mismatch: boolean;
}

export const NO_MARKS: OrderMarks = { accepted: false, mismatch: false };
export const hasOrderMark = ({ accepted, mismatch }: OrderMarks) => accepted || mismatch;
export const mergeOrderMarks = (a: OrderMarks, b: OrderMarks): OrderMarks => ({ accepted: a.accepted || b.accepted, mismatch: a.mismatch || b.mismatch });

/** 브라우저에 남긴 값은 조작될 수 있어 형식을 확인한다. 두 표시가 모두 boolean이 아니면 null이다. */
export function parseOrderMarks(value: object): OrderMarks | null {
  const { accepted, mismatch } = value as { accepted?: unknown; mismatch?: unknown };
  return typeof accepted === 'boolean' && typeof mismatch === 'boolean' ? { accepted, mismatch } : null;
}

/** history.state에 남길 값. 표시가 없으면 null이다. */
export const orderMarkState = (orderId: string, marks: OrderMarks) => (hasOrderMark(marks) ? { donationOrder: { orderId, ...marks } } : null);

/** history.state는 다른 화면의 값일 수 있어 주문 ID도 확인한다. */
export function readOrderMarks(state: unknown, orderId: string): OrderMarks {
  if (typeof state !== 'object' || state === null) return NO_MARKS;
  const { donationOrder } = state as { donationOrder?: unknown };
  if (typeof donationOrder !== 'object' || donationOrder === null) return NO_MARKS;
  const { orderId: marked } = donationOrder as { orderId?: unknown };
  if (typeof marked !== 'string' || !isDonationOrderId(marked) || !isSameOrderId(marked, orderId)) return NO_MARKS;
  return parseOrderMarks(donationOrder) ?? NO_MARKS;
}
