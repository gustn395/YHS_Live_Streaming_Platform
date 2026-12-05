import { describe, expect, it } from 'vitest';
import { readBroadcastId } from './detailId';

// FE-T087: 상세 경로의 방송 ID(FE-D101 (2)). 양의 10진 정수이고 JS 안전 정수 이하일 때만 요청하고, 앞자리 0은 같은 숫자로 정규화한다.
describe('readBroadcastId', () => {
  it('양의 10진 정수는 그대로 쓴다', () => {
    expect(readBroadcastId('7')).toEqual({ kind: 'valid', id: 7 });
    expect(readBroadcastId(String(Number.MAX_SAFE_INTEGER))).toEqual({ kind: 'valid', id: Number.MAX_SAFE_INTEGER });
  });

  it('앞자리 0은 같은 숫자의 표준 표기로 정규화한다', () => {
    expect(readBroadcastId('007')).toEqual({ kind: 'normalize', id: 7 });
  });

  it.each([undefined, '', 'abc', '0', '000', '-1', '+1', '1.5', '1e3', ' 1', '١', String(Number.MAX_SAFE_INTEGER + 1), '9223372036854775807'])(
    '%j는 요청하지 않는 ID다',
    (raw) => {
      expect(readBroadcastId(raw)).toEqual({ kind: 'invalid' });
    },
  );
});
