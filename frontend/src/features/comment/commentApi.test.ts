import { http, HttpResponse } from 'msw';
import { describe, expect, it, vi } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { server } from '../../test/msw/server';
import { createComment, deleteComment, fetchComments, parseCommentPage, updateComment } from './commentApi';

// FE-T111: 공개 댓글 목록 계약(CM-D014~CM-D016, CommentPageResponse)과 응답 검사. 응답은 Backend 계약을 옮긴 테스트 값이다.
const item = (over: Record<string, unknown> = {}) => ({
  id: 100,
  broadcastId: 5,
  authorId: 3,
  authorNickname: '시청자01',
  content: '방송 잘 봤습니다!',
  createdAt: '2026-12-17T01:00:00.123456Z',
  updatedAt: '2026-12-17T01:00:00.123456Z',
  ...over,
});
const body = (over: Record<string, unknown> = {}) => ({ items: [item()], page: 0, size: 20, totalElements: 1, totalPages: 1, ...over });

describe('fetchComments', () => {
  it('화면의 3페이지를 page=2로 조회하고 size는 보내지 않는다', async () => {
    let url: URL | undefined;
    server.use(
      http.get('*/api/v1/broadcasts/5/comments', ({ request }) => {
        url = new URL(request.url);
        return HttpResponse.json(body({ page: 2, totalElements: 41, totalPages: 3 }));
      }),
    );
    const client = createApiClient();
    const request = vi.spyOn(client, 'request');
    const page = await fetchComments(client, 5, 3);
    expect(request.mock.calls[0]![0].authScope).toBe('none'); // 공개 조회는 인증 상태에 영향을 주지 않는다(FE-D010)
    expect(url?.search).toBe('?page=2');
    expect(page).toEqual({ items: [item()], page: 2, size: 20, totalElements: 41, totalPages: 3 });
  });

  it('형식이 어긋난 응답은 invalid-response로 끝난다', async () => {
    server.use(http.get('*/api/v1/broadcasts/5/comments', () => HttpResponse.json(body({ items: [item({ content: null })] }))));
    const error = await fetchComments(createApiClient(), 5, 1).catch((e: unknown) => e);
    expect(isApiError(error) && error.failure.kind).toBe('invalid-response');
  });
});

describe('parseCommentPage', () => {
  it('댓글이 없거나 마지막 페이지를 넘은 빈 페이지는 정상이다', () => {
    expect(parseCommentPage(body({ items: [], totalElements: 0, totalPages: 0 }), 200, 5, 0).items).toEqual([]);
    expect(parseCommentPage(body({ items: [], page: 4, totalElements: 21, totalPages: 2 }), 200, 5, 4).totalPages).toBe(2);
  });

  it.each([
    ['200이 아닌 성공 상태', body(), 204],
    ['배열 본문', [], 200],
    ['items 없음', body({ items: undefined }), 200],
    ['요청과 다른 페이지', body({ page: 1 }), 200],
    ['size보다 많은 항목', body({ items: [item(), item({ id: 99 })], size: 1, totalElements: 2, totalPages: 2 }), 200],
    ['전체 수와 맞지 않는 전체 페이지 수', body({ totalElements: 21 }), 200],
    ['다른 방송의 댓글', body({ items: [item({ broadcastId: 6 })] }), 200],
    ['양의 정수가 아닌 댓글 ID', body({ items: [item({ id: 0 })] }), 200],
    ['양의 정수가 아닌 작성자 ID', body({ items: [item({ authorId: '3' })] }), 200],
    ['문자열이 아닌 닉네임', body({ items: [item({ authorNickname: null })] }), 200],
    ['시각 형식 오류', body({ items: [item({ updatedAt: '2026-12-17 10:00' })] }), 200],
  ])('%s는 거부한다', (_, data, status) => {
    expect(() => parseCommentPage(data, status, 5, 0)).toThrow();
  });
});

describe('작성·수정·삭제 (FE-T112, CM-D012·CM-D017·CM-D018)', () => {
  function recorded(method: 'post' | 'patch' | 'delete', path: string, respond: () => Response) {
    const seen: { body: string }[] = [];
    document.cookie = 'XSRF-TOKEN=test-token; path=/';
    server.use(
      http[method](path, async ({ request }) => {
        seen.push({ body: await request.text() });
        return respond();
      }),
    );
    const client = createApiClient();
    client.attachAuthBridge({ currentEpoch: () => 1, sessionSignal: () => new AbortController().signal, recoverSession: async () => 'unavailable' });
    return { client, request: vi.spyOn(client, 'request'), seen };
  }
  const kind = async (promise: Promise<unknown>) => {
    const error = await promise.catch((e: unknown) => e);
    return isApiError(error) ? error.failure.kind : error;
  };

  it('작성은 session 범위로 본문과 화면이 보여 준 회원 ID를 보내고 201의 저장된 댓글을 돌려준다(FE-D189)', async () => {
    const { client, request, seen } = recorded('post', '*/api/v1/broadcasts/5/comments', () => HttpResponse.json(item(), { status: 201 }));
    await expect(createComment(client, 5, 7, '방송 잘 봤습니다!')).resolves.toEqual(item());
    expect(request.mock.calls[0]![0].authScope).toBe('session');
    expect(seen).toEqual([{ body: JSON.stringify({ content: '방송 잘 봤습니다!', expectedMemberId: 7 }) }]);
  });

  it('수정은 200의 저장된 댓글을 돌려준다', async () => {
    const { client, request, seen } = recorded('patch', '*/api/v1/broadcasts/5/comments/100', () => HttpResponse.json(item({ content: '고침' })));
    await expect(updateComment(client, 5, 100, '고침')).resolves.toEqual(item({ content: '고침' }));
    expect(request.mock.calls[0]![0].authScope).toBe('session');
    expect(seen).toEqual([{ body: JSON.stringify({ content: '고침' }) }]);
  });

  it('삭제는 204만 성공이다', async () => {
    const ok = recorded('delete', '*/api/v1/broadcasts/5/comments/100', () => new HttpResponse(null, { status: 204 }));
    await expect(deleteComment(ok.client, 5, 100)).resolves.toBeUndefined();
    expect(ok.request.mock.calls[0]![0].authScope).toBe('session');
    const other = recorded('delete', '*/api/v1/broadcasts/5/comments/100', () => HttpResponse.json({}));
    expect(await kind(deleteComment(other.client, 5, 100))).toBe('invalid-response');
  });

  it('상태나 대상이 계약과 다른 성공 응답은 invalid-response다', async () => {
    const created = recorded('post', '*/api/v1/broadcasts/5/comments', () => HttpResponse.json(item()));
    expect(await kind(createComment(created.client, 5, 7, '글'))).toBe('invalid-response');
    const updated = recorded('patch', '*/api/v1/broadcasts/5/comments/100', () => HttpResponse.json(item({ id: 101 })));
    expect(await kind(updateComment(updated.client, 5, 100, '글'))).toBe('invalid-response');
  });
});
