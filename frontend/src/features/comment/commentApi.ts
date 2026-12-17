import type { ApiClient } from '../../shared/api/apiClient';
import { parseIsoInstant } from '../../shared/time/isoInstant';

/** 댓글(CommentResponse, CM-D012). 본문은 HTML로 해석하지 않는 일반 텍스트다. 시각은 ISO-8601 문자열 그대로 둔다. */
export interface Comment {
  id: number;
  broadcastId: number;
  authorId: number;
  authorNickname: string;
  content: string;
  createdAt: string;
  updatedAt: string;
}

/** 공개 목록 한 페이지(CommentPageResponse, CM-D014). page는 API 기준 0부터다. */
export interface CommentPage {
  items: Comment[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

const MAX_PAGE_SIZE = 100;

const isPositiveId = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v > 0;
const isCount = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;
/** 시각은 Backend Instant 형식만 받는다(FE-D043). 표시용으로 원문 문자열을 그대로 돌려준다. */
function instant(value: unknown, name: string): string {
  parseIsoInstant(value, name);
  return value as string;
}

function parseComment(data: unknown, expectedBroadcastId: number): Comment {
  if (typeof data !== 'object' || data === null) throw new Error('댓글 항목 형식 오류');
  const { id, broadcastId, authorId, authorNickname, content, createdAt, updatedAt } = data as Record<string, unknown>;
  if (!isPositiveId(id) || !isPositiveId(authorId)) throw new Error('댓글 ID 형식 오류');
  if (broadcastId !== expectedBroadcastId) throw new Error('다른 방송의 댓글');
  if (typeof authorNickname !== 'string' || typeof content !== 'string') throw new Error('댓글 문자열 형식 오류');
  return {
    id,
    broadcastId: expectedBroadcastId,
    authorId,
    authorNickname,
    content,
    createdAt: instant(createdAt, 'createdAt'),
    updatedAt: instant(updatedAt, 'updatedAt'),
  };
}

/**
 * CommentPageResponse 계약 검사. 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다.
 * 목록과 전체 수의 조회 시점이 달라 둘이 일시적으로 맞지 않을 수 있으므로(CM-D014 (4)) 항목 수와 전체 수는 비교하지 않는다.
 */
export function parseCommentPage(data: unknown, status: number, broadcastId: number, expectedPage: number): CommentPage {
  if (status !== 200) throw new Error('댓글 목록 응답 상태 오류');
  if (typeof data !== 'object' || data === null || Array.isArray(data)) throw new Error('댓글 목록 응답 형식 오류');
  const { items, page, size, totalElements, totalPages } = data as Record<string, unknown>;
  if (!Array.isArray(items)) throw new Error('items 형식 오류');
  if (page !== expectedPage) throw new Error('page 불일치');
  if (!isCount(size) || size < 1 || size > MAX_PAGE_SIZE || items.length > size) throw new Error('size 형식 오류');
  if (!isCount(totalElements) || totalPages !== Math.ceil(totalElements / size)) throw new Error('전체 수 형식 오류');
  return { items: items.map((item) => parseComment(item, broadcastId)), page: expectedPage, size, totalElements, totalPages };
}

/** 공개 댓글 목록 조회(CM-D014). page는 화면 기준 1부터다. 공개 API라 `none` 범위이고 페이지 크기는 보내지 않는다(기본 20). */
export function fetchComments(client: ApiClient, broadcastId: number, page: number, signal?: AbortSignal): Promise<CommentPage> {
  const apiPage = page - 1;
  return client.request(
    {
      method: 'get',
      path: `/v1/broadcasts/${broadcastId}/comments`,
      authScope: 'none',
      params: { page: apiPage },
      ...(signal === undefined ? {} : { signal }),
    },
    (data, status) => parseCommentPage(data, status, broadcastId, apiPage),
  );
}
