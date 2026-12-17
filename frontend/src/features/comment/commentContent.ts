/** 정규화한 본문의 최대 코드 포인트 수(CM-D008 (4)). */
export const COMMENT_CONTENT_MAX = 1000;

/** 줄바꿈·탭을 뺀 제어 문자와 짝이 없는 surrogate(CM-D008 (1)). */
const INVALID = /(?![\n\r\t])[\p{Cc}\p{Cs}]/u;
/**
 * 서버가 앞뒤에서 지우는 문자(Java `String.strip()`). JavaScript `trim()`은 U+00A0·U+FEFF 등을 더 지워 서버와 길이가 달라지므로 쓰지 않는다.
 * Java가 함께 지우는 나머지 제어 문자는 INVALID에서 이미 거부된다.
 */
const STRIPPED = /[\n\t]|(?![\u00a0\u2007\u202f])\p{Z}/u;
/** 보이는 글자가 없는 본문: 공백류와 서식 문자뿐이다(CM-D008 (3)). */
const BLANK = /^[\n\t\p{Z}\p{Cf}]*$/u;

export interface CheckedContent {
  /** 서버에 보낼 정규화한 본문. */
  content: string;
  /** 정규화한 본문의 코드 포인트 수. */
  length: number;
  /** 보낼 수 없는 이유. 보낼 수 있으면 null. */
  problem: 'blank' | 'tooLong' | 'invalidCharacter' | null;
}

/** 댓글 본문을 서버와 같은 규칙으로 정규화하고 검사한다(CM-D008). 작성과 수정이 같이 쓴다. 최종 판정은 서버다. */
export function checkCommentContent(raw: string): CheckedContent {
  const text = raw.replace(/\r\n?/g, '\n');
  // 양 끝에서 한 번씩만 훑는다. 지우는 문자는 모두 UTF-16 한 단위다
  let start = 0;
  let end = text.length;
  while (start < end && STRIPPED.test(text.charAt(start))) start += 1;
  while (end > start && STRIPPED.test(text.charAt(end - 1))) end -= 1;
  const content = text.slice(start, end);
  const length = [...content].length;
  const problem = INVALID.test(raw) ? 'invalidCharacter' : BLANK.test(content) ? 'blank' : length > COMMENT_CONTENT_MAX ? 'tooLong' : null;
  return { content, length, problem };
}
