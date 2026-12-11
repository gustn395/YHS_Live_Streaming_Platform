import { describe, expect, it } from 'vitest';
import { isMediaUrl, toSessionUrl } from './mediaUrl';

// FE-T099 (2): 미디어 URL·Location은 동일 출처와 허용 경로만 쓴다(FE-D110).
const ORIGIN = window.location.origin;
const HEX = '0123456789abcdef0123456789abcdef';
const WHIP = `${ORIGIN}/live/${HEX}/whip`;
const SESSION = '3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b';

describe('isMediaUrl', () => {
  it('같은 출처의 허용 경로를 받는다', () => {
    expect(isMediaUrl(WHIP, 'whip')).toBe(true);
    expect(isMediaUrl(`${ORIGIN}/live/${HEX}/whep`, 'whep')).toBe(true);
  });

  it.each([
    ['다른 출처', `https://evil.example/live/${HEX}/whip`],
    ['다른 포트', `http://localhost:8443/live/${HEX}/whip`],
    ['다른 종류', `${ORIGIN}/live/${HEX}/whep`],
    ['대문자 hex', `${ORIGIN}/live/${HEX.toUpperCase()}/whip`],
    ['hex 길이', `${ORIGIN}/live/abc/whip`],
    ['다른 경로', `${ORIGIN}/api/v1/members/me`],
    ['상위 경로', `${ORIGIN}/live/${HEX}/../${HEX}/whip`],
    ['쿼리', `${WHIP}?a=1`],
    ['조각', `${WHIP}#a`],
    ['끝 슬래시', `${WHIP}/`],
    ['줄바꿈', `${WHIP}\n`],
    ['사용자 정보', WHIP.replace('://', '://user:pass@')],
    ['상대 경로', `/live/${HEX}/whip`],
    ['빈 문자열', ''],
  ])('%s는 거부한다', (_, url) => {
    expect(isMediaUrl(url, 'whip')).toBe(false);
  });
});

describe('toSessionUrl', () => {
  it.each([
    ['절대 경로', `/live/${HEX}/whip/${SESSION}`],
    ['같은 출처 절대 URL', `${WHIP}/${SESSION}`],
  ])('%s Location을 세션 URL로 바꾼다', (_, location) => {
    expect(toSessionUrl(location, WHIP)).toBe(`${WHIP}/${SESSION}`);
  });

  it.each([
    ['없음', null],
    ['빈 값', ''],
    ['다른 출처', `https://evil.example/live/${HEX}/whip/${SESSION}`],
    ['출처 생략 URL', `//evil.example/live/${HEX}/whip/${SESSION}`],
    ['다른 방송', `/live/${'f'.repeat(32)}/whip/${SESSION}`],
    ['다른 종류', `/live/${HEX}/whep/${SESSION}`],
    ['API 경로', '/api/v1/members/me'],
    ['상위 경로', `/live/${HEX}/whip/../../../api/v1/members/me`],
    ['세션 형식', `/live/${HEX}/whip/abc`],
    ['하위 경로', `/live/${HEX}/whip/${SESSION}/x`],
    ['쿼리', `/live/${HEX}/whip/${SESSION}?a=1`],
    ['해석 불가', 'http://['],
  ])('%s Location은 거부한다', (_, location) => {
    expect(toSessionUrl(location, WHIP)).toBeNull();
  });
});
