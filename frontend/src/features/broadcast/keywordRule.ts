/** 검색어 최대 길이(code point). Backend BroadcastService.MAX_KEYWORD_LENGTH와 같다(BC-D032). */
export const MAX_KEYWORD_LENGTH = 150;

export type KeywordCheck = { type: 'none' } | { type: 'valid'; keyword: string } | { type: 'invalid' };

/**
 * Java `Character.isWhitespace` 문자 집합. JS `trim()`과 달리 U+00A0·U+2007·U+202F·U+FEFF는 넣지 않고 U+001C~U+001F는 넣는다.
 * `String.strip()`과 `String.isBlank()`가 이 기준이다(FE-D096 (1)).
 */
const JAVA_WHITESPACE = '\\u0009-\\u000D\\u001C-\\u001F\\u0020\\u1680\\u2000-\\u2006\\u2008-\\u200A\\u2028\\u2029\\u205F\\u3000';
const EDGE_WHITESPACE = new RegExp(`^[${JAVA_WHITESPACE}]+|[${JAVA_WHITESPACE}]+$`, 'g');
/** Java `Character.getType`이 CONTROL·FORMAT인 문자(Unicode Cc·Cf). */
const FORBIDDEN = /[\p{Cc}\p{Cf}]/u;
/** 짝 없는 서로게이트. Backend 규칙이 아니라 UTF-8 URL로 보낼 수 없는 FE 직렬화 제약이다(④ 설계 세부 1). */
const LONE_SURROGATE = /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/;

/** Java `String.strip()`과 같은 앞뒤 공백 제거. */
export function javaStrip(value: string): string {
  return value.replace(EDGE_WHITESPACE, '');
}

/** 검색어 규칙(BC-D032): strip 뒤 비면 검색 없음, 1~150 code point, Cc·Cf 불가. 최종 판정은 Backend다. */
export function checkKeyword(raw: string): KeywordCheck {
  const keyword = javaStrip(raw);
  if (keyword === '') return { type: 'none' };
  if (LONE_SURROGATE.test(keyword) || FORBIDDEN.test(keyword) || [...keyword].length > MAX_KEYWORD_LENGTH) return { type: 'invalid' };
  return { type: 'valid', keyword };
}
