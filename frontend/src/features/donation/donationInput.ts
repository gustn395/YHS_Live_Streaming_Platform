/** 후원 금액 범위(원, DN-D004). */
export const DONATION_AMOUNT_MIN = 1_000;
export const DONATION_AMOUNT_MAX = 1_000_000;
/** 정리한 메시지의 최대 코드 포인트 수(DN-D021). */
export const DONATION_MESSAGE_MAX = 300;

/** 숫자만 또는 세 자리마다 쉼표를 찍은 정수. */
const INTEGER = /^(?:\d+|\d{1,3}(?:,\d{3})+)$/;

export type AmountProblem = 'blank' | 'notInteger' | 'range';
export type CheckedAmount = { amount: number; problem: null } | { amount: null; problem: AmountProblem };

/** 금액 입력을 검사한다. 최종 판정은 서버다. */
export function checkDonationAmount(raw: string): CheckedAmount {
  const text = raw.trim();
  if (text === '') return { amount: null, problem: 'blank' };
  if (!INTEGER.test(text)) return { amount: null, problem: 'notInteger' };
  const amount = Number(text.replaceAll(',', ''));
  if (amount < DONATION_AMOUNT_MIN || amount > DONATION_AMOUNT_MAX) return { amount: null, problem: 'range' };
  return { amount, problem: null };
}

/** 제어 문자(줄바꿈·탭 포함)와 짝이 없는 surrogate. */
const INVALID = /[\p{Cc}\p{Cs}]/u;
/** 서버가 앞뒤에서 지우는 문자(Java `String.strip()`). `trim()`은 U+00A0 등을 더 지워 서버와 달라지므로 쓰지 않는다. 제어 문자는 INVALID가 먼저 거부한다. */
const STRIPPED = /(?![\u00a0\u2007\u202f])\p{Z}/u;
/** 보이는 글자가 없는 메시지: 공백류와 서식 문자뿐이다. */
const BLANK = /^[\p{Z}\p{Cf}]*$/u;

export interface CheckedMessage {
  /** 서버에 보낼 정리한 메시지. 보이는 글자가 없으면 null(메시지 없음). */
  message: string | null;
  /** 앞뒤 공백을 지운 메시지의 코드 포인트 수. */
  length: number;
  problem: 'tooLong' | 'invalidCharacter' | null;
}

/** 후원 메시지를 서버와 같은 규칙으로 정리하고 검사한다(DN-D021). 최종 판정은 서버다. */
export function checkDonationMessage(raw: string): CheckedMessage {
  // 지우는 문자는 모두 UTF-16 한 단위다
  let start = 0;
  let end = raw.length;
  while (start < end && STRIPPED.test(raw.charAt(start))) start += 1;
  while (end > start && STRIPPED.test(raw.charAt(end - 1))) end -= 1;
  const text = raw.slice(start, end);
  const length = [...text].length;
  if (INVALID.test(raw)) return { message: text, length, problem: 'invalidCharacter' };
  if (BLANK.test(text)) return { message: null, length, problem: null };
  return { message: text, length, problem: length > DONATION_MESSAGE_MAX ? 'tooLong' : null };
}
