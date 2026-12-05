import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { server } from '../../test/msw/server';
import { fetchBroadcastDetail, isBroadcastNotFound, parseBroadcastDetail } from './broadcastApi';

// FE-T088: 방송 상세 계약(BC-D026, BroadcastResponse)과 응답 검사(FE-D101 (5)). 상태별 필수 시각은 Backend 불변식(BC-D022)을 따른다.
// 여기서 정의한 응답은 Backend 계약을 옮긴 테스트 값이다.
const detail = (over: Record<string, unknown> = {}) => ({
  id: 10,
  ownerId: 3,
  ownerNickname: '방송자',
  title: '개발 라이브',
  description: '설명',
  status: 'READY',
  startedAt: null,
  interruptedAt: null,
  reconnectDeadlineAt: null,
  endedAt: null,
  createdAt: '2026-12-04T09:00:00Z',
  ...over,
});
const live = { status: 'LIVE', startedAt: '2026-12-04T10:00:00Z' };
const interrupted = { ...live, status: 'INTERRUPTED', interruptedAt: '2026-12-04T10:05:00Z', reconnectDeadlineAt: '2026-12-04T10:08:00.123456Z' };
const ended = { ...live, status: 'ENDED', endedAt: '2026-12-04T11:00:00Z' };

describe('parseBroadcastDetail', () => {
  it.each([['READY', {}], ['LIVE', live], ['INTERRUPTED', interrupted], ['ENDED', ended]])('%s 응답을 받고 시각은 원문 문자열 그대로 둔다', (_, over) => {
    expect(parseBroadcastDetail(detail(over), 200, 10)).toEqual(detail(over));
  });

  it('description은 null을 받는다', () => {
    expect(parseBroadcastDetail(detail({ description: null }), 200, 10).description).toBeNull();
  });

  it.each([
    ['알 수 없는 status', { status: 'DELETED' }],
    ['요청과 다른 id', { id: 11 }],
    ['안전 정수가 아닌 ownerId', { ownerId: 2 ** 53 }],
    ['문자열이 아닌 description', { description: 1 }],
    ['시각 형식 위반(오프셋 표기)', { createdAt: '2026-12-04T09:00:00+09:00' }],
    ['LIVE인데 startedAt 없음', { ...live, startedAt: null }],
    ['INTERRUPTED인데 interruptedAt 없음', { ...interrupted, interruptedAt: null }],
    ['INTERRUPTED인데 reconnectDeadlineAt 없음', { ...interrupted, reconnectDeadlineAt: null }],
    ['ENDED인데 endedAt 없음', { ...ended, endedAt: null }],
  ])('%s은 계약 위반으로 던진다', (_, over) => {
    expect(() => parseBroadcastDetail(detail(over), 200, 10)).toThrow();
  });

  it('200이 아닌 성공 응답은 계약 위반이다', () => {
    expect(() => parseBroadcastDetail(detail(), 204, 10)).toThrow();
  });
});

describe('fetchBroadcastDetail', () => {
  it('GET /api/v1/broadcasts/{id}로 조회하고, 계약 위반은 invalid-response로 끝난다', async () => {
    let path = '';
    server.use(
      http.get('*/api/v1/broadcasts/:id', ({ request }) => {
        path = new URL(request.url).pathname;
        return HttpResponse.json(detail({ status: 'UNKNOWN' }));
      }),
    );
    const error: unknown = await fetchBroadcastDetail(createApiClient(), 10).catch((e: unknown) => e);
    expect(path).toBe('/api/v1/broadcasts/10');
    expect(isApiError(error) && error.failure.kind).toBe('invalid-response');
  });

  it('404 BROADCAST_NOT_FOUND만 찾을 수 없음으로 판정한다', async () => {
    const problem = (code: string, status: number) =>
      HttpResponse.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json' } });
    server.use(http.get('*/api/v1/broadcasts/:id', ({ params }) => (params.id === '1' ? problem('BROADCAST_NOT_FOUND', 404) : problem('COMMON_NOT_FOUND', 404))));
    const client = createApiClient();
    expect(isBroadcastNotFound(await fetchBroadcastDetail(client, 1).catch((e: unknown) => e))).toBe(true);
    expect(isBroadcastNotFound(await fetchBroadcastDetail(client, 2).catch((e: unknown) => e))).toBe(false);
  });
});
