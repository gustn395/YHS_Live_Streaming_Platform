import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { server } from '../../test/msw/server';
import { fetchChatHistory } from './chatApi';

// FE-T104: 기록 조회는 공통 REST Client로 부르고(FE-D007) 응답 형식은 CH-D012 (4)다.
const ITEM = {
  messageId: 1001,
  broadcastId: 10,
  senderId: 3,
  senderNickname: '시청자01',
  messageType: 'TEXT',
  content: '안녕하세요!',
  createdAt: '2026-11-17T01:00:00Z',
};
const CHATS = '*/api/v1/broadcasts/10/chats';

async function failureOf(promise: Promise<unknown>) {
  const error: unknown = await promise.then(
    () => null,
    (e: unknown) => e,
  );
  if (!isApiError(error)) throw new Error('ApiError가 아니다');
  return error.failure;
}

describe('fetchChatHistory', () => {
  it('공개 GET으로 before·size를 쿼리에 싣고 응답을 돌려준다', async () => {
    let url: URL | null = null;
    server.use(
      http.get(CHATS, ({ request }) => {
        url = new URL(request.url);
        return HttpResponse.json({ items: [ITEM], nextCursor: 1001, hasNext: true });
      }),
    );

    const page = await fetchChatHistory(createApiClient(), 10, { before: 2000, size: 30 });

    expect(page).toEqual({ items: [ITEM], nextCursor: 1001, hasNext: true });
    expect(url!.searchParams.get('before')).toBe('2000');
    expect(url!.searchParams.get('size')).toBe('30');
  });

  it('before·size를 주지 않으면 쿼리 없이 부른다(서버 기본값)', async () => {
    let search = 'x';
    server.use(
      http.get(CHATS, ({ request }) => {
        search = new URL(request.url).search;
        return HttpResponse.json({ items: [], nextCursor: null, hasNext: false });
      }),
    );

    await expect(fetchChatHistory(createApiClient(), 10)).resolves.toEqual({ items: [], nextCursor: null, hasNext: false });
    expect(search).toBe('');
  });

  it.each<[string, Record<string, unknown>]>([
    ['items가 배열이 아님', { items: null, nextCursor: null, hasNext: false }],
    ['다른 방송의 항목', { items: [{ ...ITEM, broadcastId: 11 }], nextCursor: null, hasNext: false }],
    ['messageId가 정수가 아님', { items: [{ ...ITEM, messageId: '1001' }], nextCursor: null, hasNext: false }],
    ['content가 문자열이 아님', { items: [{ ...ITEM, content: 5 }], nextCursor: null, hasNext: false }],
    ['createdAt이 시각이 아님', { items: [{ ...ITEM, createdAt: 'yesterday' }], nextCursor: null, hasNext: false }],
    ['hasNext가 불리언이 아님', { items: [], nextCursor: null, hasNext: 'no' }],
    ['hasNext=true인데 nextCursor 없음', { items: [ITEM], nextCursor: null, hasNext: true }],
    ['hasNext=false인데 nextCursor 있음', { items: [ITEM], nextCursor: 1001, hasNext: false }],
  ])('응답 형식 오류(%s)는 공통 오류 invalid-response다', async (_name, body) => {
    server.use(http.get(CHATS, () => HttpResponse.json(body as never)));

    expect((await failureOf(fetchChatHistory(createApiClient(), 10))).kind).toBe('invalid-response');
  });

  it('서버 오류는 공통 Client가 정규화한 그대로 전달한다', async () => {
    server.use(
      http.get(CHATS, () =>
        HttpResponse.json({ code: 'BROADCAST_NOT_FOUND' }, { status: 404, headers: { 'Content-Type': 'application/problem+json' } }),
      ),
    );

    expect(await failureOf(fetchChatHistory(createApiClient(), 10))).toMatchObject({ kind: 'http', status: 404 });
  });
});
