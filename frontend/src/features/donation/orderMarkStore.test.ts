import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { keepOrderMarksOf, loadOrderMarks, ORDER_MARKS_KEY, saveOrderMarks } from './orderMarkStore';
import { NO_MARKS } from './paymentReturn';

// FE-D220·FE-D221: 재로그인으로 앱이 다시 로드돼도 남는 주문 표시.
const A = '7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f';
const B = '0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b';
const ACCEPTED = { accepted: true, mismatch: false };
const MISMATCH = { accepted: false, mismatch: true };
const BOTH = { accepted: true, mismatch: true };

beforeEach(() => sessionStorage.clear());
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('주문 표시 저장', () => {
  it('주문마다 따로 저장하고, 지우면 그 주문만 지운다', () => {
    saveOrderMarks(A, 7, { accepted: true });
    saveOrderMarks(B, 7, { mismatch: true });
    expect([loadOrderMarks(A, 7), loadOrderMarks(B, 7)]).toEqual([ACCEPTED, MISMATCH]);
    expect(loadOrderMarks(A.toUpperCase(), 7)).toEqual(ACCEPTED);
    saveOrderMarks(A, 7, { accepted: false });
    expect([loadOrderMarks(A, 7), loadOrderMarks(B, 7)]).toEqual([NO_MARKS, MISMATCH]);
    saveOrderMarks(B, 7, NO_MARKS);
    expect(sessionStorage.getItem(ORDER_MARKS_KEY)).toBeNull();
  });

  it('두 표시는 서로 덮어쓰지 않고 하나만 지울 수 있다', () => {
    saveOrderMarks(A, 7, { accepted: true });
    saveOrderMarks(A, 7, { mismatch: true });
    expect(loadOrderMarks(A, 7)).toEqual(BOTH);
    saveOrderMarks(A, 7, { accepted: false });
    expect(loadOrderMarks(A, 7)).toEqual(MISMATCH);
  });

  it('로그인을 확인하기 전에 남긴 불일치도 앞서 받은 202 표시를 지우지 않는다', () => {
    saveOrderMarks(A, 7, { accepted: true });
    saveOrderMarks(A, null, { mismatch: true });
    expect(loadOrderMarks(A, 7)).toEqual(BOTH);
  });

  it('다른 회원의 표시는 읽지 않고, 회원이 바뀌면 지운다', () => {
    saveOrderMarks(A, 7, BOTH);
    expect(loadOrderMarks(A, 8)).toEqual(NO_MARKS);
    keepOrderMarksOf(8);
    expect(loadOrderMarks(A, 7)).toEqual(NO_MARKS);
    expect(sessionStorage.getItem(ORDER_MARKS_KEY)).toBeNull();
  });

  it('다른 회원이 표시를 저장하면 이전 회원의 표시를 지우고 합치지 않는다', () => {
    saveOrderMarks(A, 7, { accepted: true });
    saveOrderMarks(B, 7, { mismatch: true });
    saveOrderMarks(A, 8, { mismatch: true });
    expect([loadOrderMarks(A, 8), loadOrderMarks(B, 7)]).toEqual([MISMATCH, NO_MARKS]);
  });

  it('로그인 전에 남긴 표시는 처음 확인한 회원의 것이 된다', () => {
    saveOrderMarks(A, null, { mismatch: true });
    expect(loadOrderMarks(A, 7)).toEqual(MISMATCH);
    keepOrderMarksOf(7);
    expect(loadOrderMarks(A, 8)).toEqual(NO_MARKS);
    keepOrderMarksOf(7);
    expect(loadOrderMarks(A, 7)).toEqual(MISMATCH);
  });

  it.each([
    ['JSON이 아님', '{'],
    ['배열', '[]'],
    ['null', 'null'],
    ['플래그 형식이 다름', JSON.stringify({ [A]: { memberId: 7, accepted: 'true', mismatch: true } })],
    ['플래그가 없음', JSON.stringify({ [A]: { memberId: 7, mismatch: true } })],
    ['회원 형식이 다름', JSON.stringify({ [A]: { memberId: '7', ...ACCEPTED } })],
    ['항목이 null', JSON.stringify({ [A]: null })],
    ['주문 ID가 아님', JSON.stringify({ x: { memberId: 7, ...ACCEPTED } })],
  ])('값이 잘못됐으면(%s) 표시가 없는 것으로 보고 다시 저장할 수 있다', (_, value) => {
    sessionStorage.setItem(ORDER_MARKS_KEY, value);
    expect(loadOrderMarks(A, 7)).toEqual(NO_MARKS);
    saveOrderMarks(A, 7, { accepted: true });
    expect(loadOrderMarks(A, 7)).toEqual(ACCEPTED);
  });

  it('저장소를 쓸 수 없어도 예외 없이 표시가 없는 것으로 본다', () => {
    const fail = () => {
      throw new DOMException('denied', 'SecurityError');
    };
    const useAll = () => {
      saveOrderMarks(A, 7, { accepted: true });
      saveOrderMarks(A, 7, NO_MARKS);
      keepOrderMarksOf(8);
      expect(loadOrderMarks(A, 7)).toEqual(NO_MARKS);
    };
    for (const method of ['getItem', 'setItem', 'removeItem'] as const) vi.spyOn(Storage.prototype, method).mockImplementation(fail);
    useAll();
    vi.restoreAllMocks();
    vi.spyOn(window, 'sessionStorage', 'get').mockImplementation(fail);
    useAll();
  });
});
