import { describe, expect, it } from 'vitest';
import { instantText, isCount, isPositiveId, parsePageEnvelope } from './responseGuards';

describe('isPositiveId', () => {
  it('1 이상의 안전한 정수만 받는다', () => {
    expect(isPositiveId(1)).toBe(true);
    expect(isPositiveId(Number.MAX_SAFE_INTEGER)).toBe(true);
    for (const v of [0, -1, 1.5, Number.MAX_SAFE_INTEGER + 1, Number.NaN, '1', null, undefined, {}]) {
      expect(isPositiveId(v)).toBe(false);
    }
  });
});

describe('isCount', () => {
  it('0 이상의 안전한 정수만 받는다', () => {
    expect(isCount(0)).toBe(true);
    expect(isCount(5)).toBe(true);
    for (const v of [-1, 0.5, Number.MAX_SAFE_INTEGER + 1, Number.POSITIVE_INFINITY, '0', null, undefined]) {
      expect(isCount(v)).toBe(false);
    }
  });
});

describe('instantText', () => {
  it('Backend Instant 형식이면 원문 문자열을 그대로 돌려준다', () => {
    expect(instantText('2026-12-20T01:02:03.123456Z', 'createdAt')).toBe('2026-12-20T01:02:03.123456Z');
  });

  it('형식이 다르거나 없는 날짜면 이름을 담아 던진다', () => {
    expect(() => instantText('2026-02-30T00:00:00Z', 'createdAt')).toThrow('createdAt 형식 오류');
    expect(() => instantText('2026-12-20T01:02:03+09:00', 'updatedAt')).toThrow('updatedAt 형식 오류');
    expect(() => instantText(null, 'startedAt')).toThrow('startedAt 형식 오류');
  });
});

describe('parsePageEnvelope', () => {
  const ok = { items: [{ a: 1 }], page: 2, size: 20, totalElements: 21, totalPages: 2 };

  it('페이지 응답의 기술적 형식이 맞으면 항목을 unknown으로 돌려준다', () => {
    expect(parsePageEnvelope(ok, 2, 100, '목록')).toEqual(ok);
  });

  it('객체가 아니면 이름을 담아 던진다', () => {
    for (const v of [null, [], 'x', 1]) expect(() => parsePageEnvelope(v, 1, 100, '댓글 목록')).toThrow('댓글 목록 응답 형식 오류');
  });

  it('items가 배열이 아니거나 요청한 페이지와 다르면 던진다', () => {
    expect(() => parsePageEnvelope({ ...ok, items: {} }, 2, 100, '목록')).toThrow('items 형식 오류');
    expect(() => parsePageEnvelope(ok, 3, 100, '목록')).toThrow('page 불일치');
  });

  it('size가 1~상한 밖이거나 항목 수가 size를 넘으면 던진다', () => {
    expect(() => parsePageEnvelope({ ...ok, size: 0, items: [] }, 2, 100, '목록')).toThrow('size 형식 오류');
    expect(() => parsePageEnvelope({ ...ok, size: 101 }, 2, 100, '목록')).toThrow('size 형식 오류');
    expect(() => parsePageEnvelope({ ...ok, size: 1, items: [1, 2] }, 2, 100, '목록')).toThrow('size 형식 오류');
  });

  it('totalPages가 ceil(totalElements / size)가 아니면 던진다', () => {
    expect(() => parsePageEnvelope({ ...ok, totalPages: 3 }, 2, 100, '목록')).toThrow('전체 수 형식 오류');
    expect(() => parsePageEnvelope({ ...ok, totalElements: -1 }, 2, 100, '목록')).toThrow('전체 수 형식 오류');
  });
});
