import { describe, expect, it } from 'vitest';
import { COMMON_RATE_LIMIT_UNAVAILABLE, MEMBER_ACCOUNT_DISABLED } from './authErrorCodes';

// RF-F35: 여러 feature가 함께 판정하는 인증·공통 오류 코드는 shared 상수 하나로 둔다. 값은 Backend 코드 문자열과 같아야 한다.
describe('여러 feature가 쓰는 인증·공통 오류 코드', () => {
  it('정지 회원(member 403)과 레이트 리밋 저장소 장애(global 503) 코드 문자열이 Backend와 같다', () => {
    expect(MEMBER_ACCOUNT_DISABLED).toBe('MEMBER_ACCOUNT_DISABLED');
    expect(COMMON_RATE_LIMIT_UNAVAILABLE).toBe('COMMON_RATE_LIMIT_UNAVAILABLE');
  });
});
