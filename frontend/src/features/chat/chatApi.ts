import { isCount, isPositiveId } from '../../shared/api/responseGuards';
import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { parseIsoInstant } from '../../shared/time/isoInstant';

/** 메시지 유형(CH-D071). DONATION은 후원 메시지다. */
export type ChatMessageType = 'TEXT' | 'DONATION';

/** 채팅 메시지 한 건(원문 4.4, CH-D012 (4)). 기록 조회 항목과 Topic `CHAT_MESSAGE`의 data가 같은 형식이다(CH-D018).
 * STOMP 계약을 함께 쓰므로 생성 타입으로 바꾸지 않고, REST 계약과 같은지만 타입 검사로 본다(RF-F42, src/test/restContract.test.ts). */
export interface ChatMessage {
  messageId: number;
  broadcastId: number;
  /** 작성자 회원 ID. 후원 메시지는 null이다(CH-D077). */
  senderId: number | null;
  senderNickname: string;
  messageType: ChatMessageType;
  /** 사용자가 쓴 본문. 화면은 HTML로 해석하지 않는다. 메시지 없는 후원만 null이다(CH-D072). */
  content: string | null;
  /** 후원 금액(원). TEXT는 null이다(CH-D072). */
  donationAmount: number | null;
  /** ISO-8601 문자열 그대로 둔다. */
  createdAt: string;
}

/** 기록 조회 응답(CH-D012 (4)). nextCursor는 hasNext=true일 때만 값이 있고, 마지막 항목의 messageId다. */
export interface ChatHistoryPage {
  items: ChatMessage[];
  nextCursor: number | null;
  hasNext: boolean;
}

export interface ChatHistoryQuery {
  /** 이 messageId 미만(CH-D012 (1)). */
  before?: number;
  /** 이 messageId 초과, 오름차순(CH-D040). before와 함께 쓰지 않는다. */
  after?: number;
  /** 이 시각(ISO-8601 UTC) 이후의 첫 메시지부터 오름차순(CH-D080). 다른 커서와 함께 쓰지 않는다. 서버가 동시 실행을 제한해 503 CHAT_HISTORY_BUSY를 줄 수 있다(CH-D083). */
  from?: string;
  /** 1~100, 없으면 서버 기본 30(CH-D012 (2)). */
  size?: number;
}


/** 이 방송의 메시지인지 확인하고 돌려준다. 어긋나면 던진다(REST는 공통 Client가 invalid-response로 바꾼다). */
export function parseChatMessage(value: unknown, broadcastId: number): ChatMessage {
  if (typeof value !== 'object' || value === null) throw new Error('메시지 형식 오류');
  const { messageId, broadcastId: owner, senderId, senderNickname, messageType, content, donationAmount = null, createdAt } = value as Record<string, unknown>;
  if (!isPositiveId(messageId)) throw new Error('messageId 형식 오류');
  if (owner !== broadcastId) throw new Error('방송 ID 불일치');
  if (typeof senderNickname !== 'string') throw new Error('senderNickname 형식 오류');
  if (messageType !== 'TEXT' && messageType !== 'DONATION') throw new Error('messageType 형식 오류');
  if (messageType === 'TEXT' ? !isPositiveId(senderId) : senderId !== null) throw new Error('senderId 형식 오류');
  if (typeof content !== 'string' && (messageType === 'TEXT' || content !== null)) throw new Error('content 형식 오류');
  // 후원 이전 Backend의 TEXT에는 donationAmount가 없다. 화면을 먼저 배포해도 채팅이 끊기지 않게 null로 읽는다(docs/chat/module.md 1.6 배포 순서)
  if (messageType === 'TEXT' ? donationAmount !== null : !isPositiveId(donationAmount)) throw new Error('donationAmount 형식 오류');
  parseIsoInstant(createdAt, 'createdAt');
  return { messageId, broadcastId, senderId: senderId as number | null, senderNickname, messageType, content: content as string | null, donationAmount: donationAmount as number | null, createdAt: createdAt as string };
}

function parseHistory(data: unknown, status: number, broadcastId: number): ChatHistoryPage {
  if (status !== 200 || typeof data !== 'object' || data === null) throw new Error('기록 조회 응답 형식 오류');
  const { items, nextCursor, hasNext } = data as Record<string, unknown>;
  if (!Array.isArray(items)) throw new Error('items 형식 오류');
  if (typeof hasNext !== 'boolean') throw new Error('hasNext 형식 오류');
  if (hasNext ? !isPositiveId(nextCursor) : nextCursor !== null) throw new Error('nextCursor 형식 오류');
  return { items: items.map((item) => parseChatMessage(item, broadcastId)), nextCursor: nextCursor as number | null, hasNext };
}

function parseConnectionCount(data: unknown, status: number, broadcastId: number): number | null {
  if (status !== 200 || typeof data !== 'object' || data === null) throw new Error('접속자 수 응답 형식 오류');
  const { broadcastId: owner, connectionCount } = data as Record<string, unknown>;
  if (owner !== broadcastId) throw new Error('방송 ID 불일치');
  if (connectionCount !== null && !isCount(connectionCount)) throw new Error('connectionCount 형식 오류');
  return connectionCount as number | null;
}

/** 채팅 접속자 수 조회(CH-D047). 사람 수가 아니라 구독이 등록된 채팅 연결 수이고(CH-D044), null은 집계 불가다(0과 다름, CH-D048). 공개 경로다. */
export function fetchChatConnectionCount(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<number | null> {
  return client.request(
    { method: 'get', path: `/v1/broadcasts/${broadcastId}/chats/connections`, authScope: 'none', ...withSignal(signal) },
    (data, status) => parseConnectionCount(data, status, broadcastId),
  );
}

/** 채팅 기록 조회(`GET /api/v1/broadcasts/{id}/chats`). 비로그인도 쓰는 공개 경로라 인증 영향 범위는 none이다(FE-D010). */
export function fetchChatHistory(client: ApiClient, broadcastId: number, query: ChatHistoryQuery = {}, signal?: AbortSignal): Promise<ChatHistoryPage> {
  const params: Record<string, number | string> = {};
  if (query.before !== undefined) params.before = query.before;
  if (query.after !== undefined) params.after = query.after;
  if (query.from !== undefined) params.from = query.from;
  if (query.size !== undefined) params.size = query.size;
  return client.request(
    {
      method: 'get',
      path: `/v1/broadcasts/${broadcastId}/chats`,
      authScope: 'none',
      ...(Object.keys(params).length === 0 ? {} : { params }),
      ...withSignal(signal),
    },
    (data, status) => parseHistory(data, status, broadcastId),
  );
}

const CHAT_MESSAGE_NOT_FOUND = 'CHAT_MESSAGE_NOT_FOUND';

/**
 * 메시지 삭제(`DELETE /api/v1/broadcasts/{id}/chats/{messageId}`). 작성자·방송 소유자인지는 서버가 판정한다(CH-D035). 이미 없는 메시지는
 * 원하는 결과이므로 성공으로 본다(FE-D160 (2)).
 */
export async function deleteChatMessage(client: ApiClient, broadcastId: number, messageId: number): Promise<void> {
  try {
    await client.request({ method: 'delete', path: `/v1/broadcasts/${broadcastId}/chats/${messageId}`, authScope: 'session' }, (_data, status) => {
      if (status !== 204) throw new Error('메시지 삭제 응답 상태 오류');
    });
  } catch (error) {
    if (isApiError(error) && error.failure.kind === 'http' && error.failure.status === 404 && error.failure.problem?.code === CHAT_MESSAGE_NOT_FOUND) return;
    throw error;
  }
}
