import { hashKey, matchQuery, QueryClient } from '@tanstack/react-query';
import { describe, expect, it } from 'vitest';
import { broadcastKeys, isDetailNotFound, notFoundDetail } from './broadcastQueries';
import { readListQuery } from './listQuery';

// FE-T121: broadcast Query Key(RF-D023 (4)). 결과에 영향을 주는 조건만, 정규화된 같은 조건은 같은 key.

const listKeyOf = (search: string) => broadcastKeys.list(readListQuery(new URLSearchParams(search)).query);

describe('broadcastKeys', () => {
  it('첫 요소는 모듈 이름이다', () => {
    expect(broadcastKeys.list({ keyword: null, page: 1 })[0]).toBe('broadcast');
    expect(broadcastKeys.detail(1)[0]).toBe('broadcast');
  });

  it('같은 조회 조건은 표기가 달라도 같은 목록 key다(기존 정규화 규칙)', () => {
    expect(hashKey(listKeyOf('page=02&keyword=%20a%20'))).toBe(hashKey(listKeyOf('keyword=a&page=2')));
    expect(hashKey(listKeyOf(''))).toBe(hashKey(listKeyOf('page=1')));
  });

  it('검색어·페이지가 다르면 다른 목록 key다', () => {
    expect(hashKey(listKeyOf('keyword=a'))).not.toBe(hashKey(listKeyOf('keyword=b')));
    expect(hashKey(listKeyOf('page=2'))).not.toBe(hashKey(listKeyOf('page=3')));
    expect(hashKey(listKeyOf('keyword=a'))).not.toBe(hashKey(listKeyOf('')));
  });

  it('상세 key는 방송마다 다르고 목록 key와 겹치지 않는다', () => {
    const client = new QueryClient();
    client.setQueryData(broadcastKeys.detail(1), 'd1');
    client.setQueryData(broadcastKeys.list({ keyword: null, page: 1 }), 'l1');
    const [detailQuery] = client.getQueryCache().findAll({ queryKey: broadcastKeys.detail(1), exact: true });

    expect(hashKey(broadcastKeys.detail(1))).not.toBe(hashKey(broadcastKeys.detail(2)));
    expect(detailQuery && matchQuery({ queryKey: broadcastKeys.list({ keyword: null, page: 1 }) }, detailQuery)).toBe(false);
  });
});

// RF-D023 (2)·DQ5: 서버가 확정한 방송 부재. 표시는 상세 Query 안에서만 쓰고 표시마다 새 객체다(이전 방문의 표시와 구분)
describe('notFoundDetail', () => {
  it('표시는 부재로 읽히고 방송 응답은 부재가 아니다', () => {
    expect(isDetailNotFound(notFoundDetail())).toBe(true);
    expect(isDetailNotFound(undefined)).toBe(false);
  });

  it('만들 때마다 다른 객체다', () => {
    expect(notFoundDetail()).not.toBe(notFoundDetail());
  });
});
