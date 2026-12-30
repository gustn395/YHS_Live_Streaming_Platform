import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { server } from '../../test/msw/server';
import { deleteChatMessage, fetchChatConnectionCount, fetchChatHistory } from './chatApi';

// FE-T104: 기록 조회는 공통 REST Client로 부르고(FE-D007) 응답 형식은 CH-D012 (4)다.
const ITEM = {
  messageId: 1001,
  broadcastId: 10,
  senderId: 3,
  senderNickname: '시청자01',
  messageType: 'TEXT',
  content: '안녕하세요!',
  donationAmount: null,
  createdAt: '2026-11-17T01:00:00Z',
};
const DONATION = { ...ITEM, messageId: 1002, senderId: null, messageType: 'DONATION', content: null, donationAmount: 5000 };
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

  it('after를 쿼리에 싣는다. 0도 보낸다(처음부터)', async () => {
    let search = '';
    server.use(
      http.get(CHATS, ({ request }) => {
        search = new URL(request.url).search;
        return HttpResponse.json({ items: [ITEM], nextCursor: null, hasNext: false });
      }),
    );

    await fetchChatHistory(createApiClient(), 10, { after: 0, size: 100 });

    expect(search).toBe('?after=0&size=100');
  });

  it('from은 시각 문자열을 그대로 보낸다(CH-D081)', async () => {
    let query: URLSearchParams | null = null;
    server.use(
      http.get(CHATS, ({ request }) => {
        query = new URL(request.url).searchParams;
        return HttpResponse.json({ items: [ITEM], nextCursor: null, hasNext: false });
      }),
    );

    await fetchChatHistory(createApiClient(), 10, { from: '2026-12-30T01:00:00.123Z', size: 40 });

    expect(Object.fromEntries(query!)).toEqual({ from: '2026-12-30T01:00:00.123Z', size: '40' });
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

  // FE-T127
  it('본문이 있거나 없는 후원 메시지가 섞인 페이지를 읽는다', async () => {
    const items = [DONATION, ITEM, { ...DONATION, messageId: 1000, content: '응원' }];
    server.use(http.get(CHATS, () => HttpResponse.json({ items, nextCursor: 1000, hasNext: true })));

    await expect(fetchChatHistory(createApiClient(), 10)).resolves.toEqual({ items, nextCursor: 1000, hasNext: true });
  });

  it('donationAmount가 없는 TEXT(후원 이전 Backend의 응답)도 null로 읽는다', async () => {
    const old = { ...ITEM, donationAmount: undefined }; // JSON으로 바꾸면 필드가 없다
    server.use(http.get(CHATS, () => HttpResponse.json({ items: [old], nextCursor: null, hasNext: false })));

    await expect(fetchChatHistory(createApiClient(), 10)).resolves.toMatchObject({ items: [{ messageId: 1001, donationAmount: null }] });
  });

  it.each<[string, Record<string, unknown>]>([
    ['본문이 null인 TEXT', { ...ITEM, content: null }],
    ['회원 ID가 null인 TEXT', { ...ITEM, senderId: null }],
    ['회원 ID가 있는 DONATION', { ...DONATION, senderId: 3 }],
    ['회원 ID 필드가 없는 DONATION', { ...DONATION, senderId: undefined }],
    ['금액이 있는 TEXT', { ...ITEM, donationAmount: 5000 }],
    ['금액이 없는 DONATION', { ...DONATION, donationAmount: null }],
    ['금액이 0인 DONATION', { ...DONATION, donationAmount: 0 }],
    ['본문이 문자열도 null도 아닌 DONATION', { ...DONATION, content: 5 }],
    ['모르는 유형', { ...ITEM, messageType: 'SYSTEM' }],
  ])('%s는 형식 오류다', async (_name, item) => {
    server.use(http.get(CHATS, () => HttpResponse.json({ items: [item], nextCursor: null, hasNext: false })));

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

// FE-T108: 접속자 수 조회(CH-D047·CH-D048)
describe('fetchChatConnectionCount', () => {
  const COUNT = `${CHATS}/connections`;

  it.each([0, 12, null])('공개 GET의 connectionCount(%s)를 돌려준다', async (connectionCount) => {
    server.use(http.get(COUNT, () => HttpResponse.json({ broadcastId: 10, connectionCount })));
    await expect(fetchChatConnectionCount(createApiClient(), 10)).resolves.toBe(connectionCount);
  });

  it.each<[string, unknown]>([
    ['다른 방송', { broadcastId: 11, connectionCount: 1 }],
    ['값 없음', { broadcastId: 10 }],
    ['음수', { broadcastId: 10, connectionCount: -1 }],
    ['소수', { broadcastId: 10, connectionCount: 1.5 }],
    ['문자열', { broadcastId: 10, connectionCount: '1' }],
    ['본문이 객체가 아님', null],
  ])('응답 형식 오류(%s)는 공통 오류 invalid-response다', async (_name, body) => {
    server.use(http.get(COUNT, () => HttpResponse.json(body as never)));
    expect((await failureOf(fetchChatConnectionCount(createApiClient(), 10))).kind).toBe('invalid-response');
  });
});

// FE-T106: 삭제 요청(FE-D160, CH-D034·CH-D035). 현재 인증에 의존하므로 session 범위다.
describe('deleteChatMessage', () => {
  function sessionClient() {
    const client = createApiClient();
    client.attachAuthBridge({ currentEpoch: () => 1, sessionSignal: () => new AbortController().signal, recoverSession: () => Promise.resolve('unavailable') });
    return client;
  }
  const problem = (status: number, code: string) => () =>
    HttpResponse.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json' } });

  it('CSRF 토큰을 싣고 DELETE하며, 204와 이미 없는 메시지(404)는 모두 성공이다', async () => {
    document.cookie = 'XSRF-TOKEN=test-token; path=/';
    let csrf: string | null = null;
    server.use(
      http.delete(`${CHATS}/:messageId`, ({ request, params }) => {
        csrf = request.headers.get('X-XSRF-TOKEN');
        return params.messageId === '1001' ? new HttpResponse(null, { status: 204 }) : problem(404, 'CHAT_MESSAGE_NOT_FOUND')();
      }),
    );
    await expect(deleteChatMessage(sessionClient(), 10, 1001)).resolves.toBeUndefined();
    expect(csrf).toBe('test-token');
    await expect(deleteChatMessage(sessionClient(), 10, 1002)).resolves.toBeUndefined();
  });

  it.each([
    [404, 'BROADCAST_NOT_FOUND'],
    [403, 'AUTH_ACCESS_DENIED'],
    [500, 'COMMON_INTERNAL_ERROR'],
  ])('%s %s는 실패다', async (status, code) => {
    document.cookie = 'XSRF-TOKEN=test-token; path=/';
    server.use(http.delete(`${CHATS}/:messageId`, problem(status, code)));
    expect(await failureOf(deleteChatMessage(sessionClient(), 10, 1001))).toMatchObject({ kind: 'http', status, problem: { code } });
  });

  it('204가 아닌 2xx는 계약 위반으로 실패한다', async () => {
    document.cookie = 'XSRF-TOKEN=test-token; path=/';
    server.use(http.delete(`${CHATS}/:messageId`, () => HttpResponse.json({}, { status: 200 })));
    expect(await failureOf(deleteChatMessage(sessionClient(), 10, 1001))).toMatchObject({ kind: 'invalid-response' });
  });
});
