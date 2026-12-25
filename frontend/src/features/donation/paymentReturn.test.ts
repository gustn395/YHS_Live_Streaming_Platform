import { describe, expect, it } from 'vitest';
import { NO_MARKS, orderMarkState, readOrderMarks, readPaymentReturn } from './paymentReturn';

// FE-T116 (3)·(5)·(7): 성공 주소의 값 해석과 history.state 표시(FE-D215·FE-D216·FE-D218)
const ID = '7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f';
const OTHER = '0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b';
const read = (query: string) => readPaymentReturn(ID, new URLSearchParams(query));

describe('readPaymentReturn', () => {
  it('값이 모두 맞으면 결제 정보다. 주문 ID의 대소문자는 구분하지 않는다', () => {
    expect(read(`paymentType=NORMAL&orderId=${ID.toUpperCase()}&paymentKey=pk_1&amount=5000`)).toEqual({ kind: 'payment', paymentKey: 'pk_1', amount: 5000 });
  });

  it.each(['', 'utm=1'])('결제 값이 하나도 없으면(%j) 없음이다', (query) => {
    expect(read(query)).toEqual({ kind: 'none' });
  });

  it.each([
    ['paymentKey 없음', `orderId=${ID}&amount=5000`],
    ['주문 ID 없음', 'paymentKey=pk_1&amount=5000'],
    ['금액 없음', `orderId=${ID}&paymentKey=pk_1`],
    ['다른 주문 ID', `orderId=${OTHER}&paymentKey=pk_1&amount=5000`],
    ['중복된 주문 ID', `orderId=${ID}&orderId=${OTHER}&paymentKey=pk_1&amount=5000`],
    ['중복된 paymentKey', `orderId=${ID}&paymentKey=pk_1&paymentKey=pk_2&amount=5000`],
    ['빈 paymentKey', `orderId=${ID}&paymentKey=&amount=5000`],
    ['공백이 있는 paymentKey', `orderId=${ID}&paymentKey=pk%201&amount=5000`],
    ['제어 문자가 있는 paymentKey', `orderId=${ID}&paymentKey=pk%001&amount=5000`],
    ['너무 긴 paymentKey', `orderId=${ID}&paymentKey=${'a'.repeat(201)}&amount=5000`],
    ['소수 금액', `orderId=${ID}&paymentKey=pk_1&amount=5000.5`],
    ['지수 금액', `orderId=${ID}&paymentKey=pk_1&amount=5e3`],
    ['0원', `orderId=${ID}&paymentKey=pk_1&amount=0`],
    ['안전한 정수를 넘는 금액', `orderId=${ID}&paymentKey=pk_1&amount=99999999999999999999`],
  ])('%s이면 불일치다', (_, query) => {
    expect(read(query)).toEqual({ kind: 'mismatch' });
  });
});

describe('history.state 표시', () => {
  it.each([
    { accepted: true, mismatch: false },
    { accepted: false, mismatch: true },
    { accepted: true, mismatch: true },
  ])('%j 표시를 그 주문에서만 읽는다', (marks) => {
    const state: unknown = JSON.parse(JSON.stringify(orderMarkState(ID, marks)));
    expect(readOrderMarks(state, ID)).toEqual(marks);
    expect(readOrderMarks(state, OTHER)).toEqual(NO_MARKS);
  });

  it('표시가 없으면 아무것도 남기지 않는다', () => expect(orderMarkState(ID, NO_MARKS)).toBeNull());

  it.each([
    null,
    undefined,
    'accepted',
    {},
    { donationOrder: null },
    { donationOrder: { orderId: ID, accepted: 'true', mismatch: false } },
    { donationOrder: { orderId: ID, accepted: true } },
    { donationOrder: { accepted: true, mismatch: true } },
  ])('정해진 형식이 아니면(%j) 없다', (state) => expect(readOrderMarks(state, ID)).toEqual(NO_MARKS));
});
