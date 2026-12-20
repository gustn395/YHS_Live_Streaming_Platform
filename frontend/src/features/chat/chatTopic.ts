import { isPositiveId } from '../../shared/api/responseGuards';
import { parseChatMessage, type ChatMessage } from './chatApi';

/** `/topic/chat/{broadcastId}`에서 받는 이벤트(CH-D018, stomp-protocol 3.1). 다른 type은 그 기능의 Issue가 더한다. */
export type ChatTopicEvent =
  | { type: 'CHAT_MESSAGE'; message: ChatMessage }
  | { type: 'MESSAGE_DELETED'; broadcastId: number; messageId: number }
  /** 방송 상태가 바뀌었다는 신호. 화면의 상태는 REST 응답만 쓰므로 알림의 값은 넘기지 않는다(FE-D162). */
  | { type: 'BROADCAST_STATUS_CHANGED' }
  | { type: 'BROADCAST_DELETED' };

function parseEvent(type: unknown, data: unknown, broadcastId: number): ChatTopicEvent | null {
  if (type === 'CHAT_MESSAGE') return { type, message: parseChatMessage(data, broadcastId) };
  if (type === 'MESSAGE_DELETED' || type === 'BROADCAST_STATUS_CHANGED' || type === 'BROADCAST_DELETED') {
    if (typeof data !== 'object' || data === null) throw new Error('data 형식 오류');
    const { broadcastId: owner, messageId } = data as Record<string, unknown>;
    if (owner !== broadcastId) throw new Error('방송 ID 불일치');
    if (type !== 'MESSAGE_DELETED') return { type };
    if (!isPositiveId(messageId)) throw new Error('messageId 형식 오류');
    return { type, broadcastId, messageId };
  }
  return null; // 모르는 type은 무시한다(CH-D018)
}

/**
 * Topic 메시지 본문을 읽는다. 모르는 type, 아는 type의 data 형식 오류, JSON 파싱 실패는 모두 null이다: 그 메시지만 버리고
 * 연결은 유지한다(FE-D144).
 */
export function parseTopicEvent(body: string, broadcastId: number): ChatTopicEvent | null {
  try {
    const envelope: unknown = JSON.parse(body);
    if (typeof envelope !== 'object' || envelope === null || Array.isArray(envelope)) return null;
    const { type, data } = envelope as Record<string, unknown>;
    return parseEvent(type, data, broadcastId);
  } catch {
    return null;
  }
}
