import { describe, expect, it } from 'vitest';
import { MAX_PAGE, readListQuery, toSearchParams } from './listQuery';

// FE-T082: URL 쿼리가 검색어·페이지의 원본이다(FE-D094). 잘못된 값은 정규화한 쿼리를 함께 돌려준다(FE-D096 (2))
const read = (search: string) => readListQuery(new URLSearchParams(search));

describe('readListQuery', () => {
  it('정상 값은 그대로 읽고 정규화가 필요 없다', () => {
    expect(read('keyword=%EA%B0%9C%EB%B0%9C&page=3')).toEqual({ query: { keyword: '개발', page: 3 }, normalized: null });
    expect(read('')).toEqual({ query: { keyword: null, page: 1 }, normalized: null });
  });

  it('기본값을 적은 page=1·page=01은 생략하고, 앞자리 0은 같은 숫자로 정규화한다(FE-D098 (2))', () => {
    expect(read('page=1')).toEqual({ query: { keyword: null, page: 1 }, normalized: new URLSearchParams('') });
    expect(read('keyword=a&page=01').normalized?.toString()).toBe('keyword=a');
    expect(read('keyword=a&page=02')).toEqual({ query: { keyword: 'a', page: 2 }, normalized: new URLSearchParams('keyword=a&page=2') });
    expect(read('page=00').query.page).toBe(1);
    expect(read(`page=000${MAX_PAGE + 1}`).query.page).toBe(1);
  });

  it('page·keyword가 여러 번 오면 첫 값 기준으로 하나만 남기고, 다른 쿼리는 그대로 둔다', () => {
    expect(read('page=2&page=x').normalized?.toString()).toBe('page=2');
    expect(read('keyword=a&keyword=b').normalized?.toString()).toBe('keyword=a');
    expect(read('ref=home&page=02').normalized?.toString()).toBe('ref=home&page=2');
    expect(read('ref=home&page=2').normalized).toBeNull();
  });

  it('정수가 아니거나 1 미만인 page는 1페이지로 정규화한다', () => {
    for (const page of ['0', '-1', '1.5', 'abc', 'Infinity', '1e3', '', ' 2', '0x10', '+2']) {
      const result = read(`keyword=a&page=${encodeURIComponent(page)}`);
      expect(result.query).toEqual({ keyword: 'a', page: 1 });
      expect(result.normalized?.toString()).toBe('keyword=a');
    }
  });

  it('Backend 허용 범위(page−1 × 20 ≤ Integer.MAX_VALUE)를 넘는 page는 1페이지로 정규화한다', () => {
    expect(MAX_PAGE).toBe(107374183);
    expect(read(`page=${MAX_PAGE}`)).toEqual({ query: { keyword: null, page: MAX_PAGE }, normalized: null });
    expect(read(`page=${MAX_PAGE + 1}`).normalized?.toString()).toBe('');
    expect(read('page=99999999999999999999').query.page).toBe(1);
  });

  it('공백뿐인 keyword는 지우고, 규칙 위반 keyword는 검색을 해제한다', () => {
    expect(read('keyword=%20%20&page=2')).toEqual({ query: { keyword: null, page: 2 }, normalized: new URLSearchParams('page=2') });
    expect(read(`keyword=${'a'.repeat(151)}&page=2`).normalized?.toString()).toBe('page=2');
    expect(read('keyword=a%00b').query.keyword).toBeNull();
  });

  it('앞뒤 공백이 있는 keyword는 strip한 값으로 정규화한다', () => {
    expect(read('keyword=%20%EA%B0%9C%EB%B0%9C%20').normalized?.toString()).toBe(new URLSearchParams('keyword=개발').toString());
  });
});

describe('toSearchParams', () => {
  it('1페이지와 검색어 없음은 쿼리에서 뺀다', () => {
    expect(toSearchParams({ keyword: null, page: 1 }).toString()).toBe('');
    expect(toSearchParams({ keyword: '개발', page: 2 }).toString()).toBe(new URLSearchParams('keyword=개발&page=2').toString());
  });
});
