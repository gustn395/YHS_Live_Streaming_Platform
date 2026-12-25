import type { ChatHistoryPage, ChatMessage } from './chatApi';

/** 정규화한 본문의 최대 코드 포인트 수(CH-D006). */
export const CHAT_CONTENT_MAX = 300;

/**
 * 서버가 본문 앞뒤에서 지우는 문자(Java `String.strip()` = `Character.isWhitespace`). JavaScript `trim()`은 U+00A0·U+FEFF 등을 더 지워
 * 서버가 저장한 본문과 달라지므로 쓰지 않는다. 채팅 본문에만 쓴다.
 */
const JAVA_SPACE = '\\t-\\r\\u001c-\\u0020\\u1680\\u2000-\\u2006\\u2008-\\u200a\\u2028\\u2029\\u205f\\u3000';
const SPACE = new RegExp(`[${JAVA_SPACE}]`);

/** 양 끝에서 한 번씩만 훑는다. 정규식 `[공백]+$`는 가운데의 긴 공백에서 길이의 제곱만큼 걸린다. */
export function stripContent(raw: string): string {
  let start = 0;
  let end = raw.length;
  while (start < end && SPACE.test(raw.charAt(start))) start += 1;
  while (end > start && SPACE.test(raw.charAt(end - 1))) end -= 1;
  return raw.slice(start, end);
}

/** 코드 포인트 수. 화면에 보이는 글자 수와 다를 수 있다(결합 이모지). */
export const contentLength = (content: string): number => [...content].length;

/** 결과를 확인할 전송 한 건. 고치지 않고 다시 보내는 동안 그대로 쓴다(FE-D155). */
export interface SendAttempt {
  clientMessageId: string;
  /** 공백을 제거한 본문. */
  content: string;
  senderId: number;
  /** 첫 전송 직전에 알던 가장 큰 messageId. 기록을 아직 못 받았으면 null이다. */
  baseline: number | null;
}

/** 이 전송의 결과로 추정되는 메시지인지. 서버가 요청 ID를 알려 주지 않아 정확한 확인은 아니다(FE-D155 (3)). 후원은 채팅 전송이 아니다(FE-D223 (3)). */
export const isSentMessage = (message: ChatMessage, attempt: SendAttempt): boolean =>
  message.messageType === 'TEXT' && message.messageId > (attempt.baseline ?? 0) && message.senderId === attempt.senderId && message.content === attempt.content;

/** 기록 조회에서 찾는다. 기준이 없으면 전송 전 메시지와 구분할 수 없어 찾지 않는다. */
export const findSentMessage = (page: ChatHistoryPage, attempt: SendAttempt): ChatMessage | null =>
  attempt.baseline === null ? null : (page.items.find((message) => isSentMessage(message, attempt)) ?? null);

/** 개인 오류(CH-D022). clientMessageId가 null이면 어느 전송의 오류인지 알 수 없다. */
export interface ChatSendError {
  code: string;
  clientMessageId: string | null;
}

/** 형식이 다르면 null이다: 그 메시지만 버리고 연결은 유지한다(FE-D144와 같은 방식). */
export function parseSendError(body: string): ChatSendError | null {
  try {
    const { code, clientMessageId } = JSON.parse(body) as Record<string, unknown>;
    if (typeof code !== 'string' || (typeof clientMessageId !== 'string' && clientMessageId !== null)) return null;
    return { code, clientMessageId };
  } catch {
    return null;
  }
}
