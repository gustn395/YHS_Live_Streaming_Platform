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

/** 저장된 댓글 한 건의 응답 검사. 상태와 대상이 계약과 다르면 던져서 invalid-response(결과 불명)가 된다. */
function parseSaved(data: unknown, status: number, expected: { status: number; broadcastId: number; id?: number }): Comment {
  if (status !== expected.status) throw new Error('댓글 저장 응답 상태 오류');
  const comment = parseComment(data, expected.broadcastId);
  if (expected.id !== undefined && comment.id !== expected.id) throw new Error('다른 댓글의 응답');
  return comment;
}

/**
 * 댓글 작성(CM-D012). 성공은 201이다. expectedMemberId는 작성창을 보여 준 회원의 ID이며, 서버가 인증한 회원과 같은지
 * 비교하는 데만 쓴다. 작성자를 정하지 않는다(CM-D024는 Issue #200 병합 전, FE-D189).
 */
export function createComment(client: ApiClient, broadcastId: number, expectedMemberId: number, content: string): Promise<Comment> {
  return client.request(
    { method: 'post', path: `/v1/broadcasts/${broadcastId}/comments`, authScope: 'session', data: { content, expectedMemberId } },
    (data, status) => parseSaved(data, status, { status: 201, broadcastId }),
  );
}

/** 댓글 수정(CM-D017). 본문이 같아도 200이다. */
export function updateComment(client: ApiClient, broadcastId: number, id: number, content: string): Promise<Comment> {
  return client.request({ method: 'patch', path: `/v1/broadcasts/${broadcastId}/comments/${id}`, authScope: 'session', data: { content } }, (data, status) =>
    parseSaved(data, status, { status: 200, broadcastId, id }),
  );
}

/** 댓글 삭제(CM-D018). 이미 지운 댓글도 204다. */
export function deleteComment(client: ApiClient, broadcastId: number, id: number): Promise<void> {
  return client.request({ method: 'delete', path: `/v1/broadcasts/${broadcastId}/comments/${id}`, authScope: 'session' }, (_data, status) => {
    if (status !== 204) throw new Error('댓글 삭제 응답 상태 오류');
  });
}
