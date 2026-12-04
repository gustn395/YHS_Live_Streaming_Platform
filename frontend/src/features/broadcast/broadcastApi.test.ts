import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { server } from '../../test/msw/server';
import { fetchPublicBroadcasts, parsePublicBroadcastPage } from './broadcastApi';

// 공개 목록 계약(BC-D031~BC-D033, PublicBroadcastPageResponse)과 응답 검사(FE-D096 (4), ④ 보완: 날짜·페이지 메타데이터).
// 여기서 정의한 응답은 Backend 계약을 옮긴 테스트 값이다.
const item = (over: Record<string, unknown> = {}) => ({
  id: 10,
  ownerId: 3,
  ownerNickname: '방송자',
  title: '개발 라이브',
  status: 'LIVE',
  startedAt: '2026-12-04T10:00:00Z',
  interruptedAt: null,
  reconnectDeadlineAt: null,
  endedAt: null,
  createdAt: '2026-12-04T09:00:00Z',
  ...over,
});
const body = (over: Record<string, unknown> = {}) => ({ items: [item()], page: 0, size: 20, totalElements: 1, totalPages: 1, ...over });

describe('fetchPublicBroadcasts', () => {
  it('GET /api/v1/broadcasts를 none 범위로 보내고 page는 0부터, size는 보내지 않는다', async () => {
    let url: URL | undefined;
    server.use(
      http.get('*/api/v1/broadcasts', ({ request }) => {
        url = new URL(request.url);
        return HttpResponse.json(body({ page: 2 }));
      }),
    );
    const page = await fetchPublicBroadcasts(createApiClient(), { keyword: '개발 라이브', page: 3 });
    expect(url?.searchParams.get('page')).toBe('2');
    expect(url?.searchParams.get('keyword')).toBe('개발 라이브');
    expect(url?.searchParams.has('size')).toBe(false);
    expect(page.items[0]).toMatchObject({ id: 10, title: '개발 라이브', status: 'LIVE' });
  });

  it('검색어가 없으면 keyword를 보내지 않는다', async () => {
    let url: URL | undefined;
    server.use(
      http.get('*/api/v1/broadcasts', ({ request }) => {
        url = new URL(request.url);
        return HttpResponse.json(body());
      }),
    );
    await fetchPublicBroadcasts(createApiClient(), { keyword: null, page: 1 });
    expect(url?.searchParams.has('keyword')).toBe(false);
  });

  it('형식이 어긋난 응답은 invalid-response로 끝난다', async () => {
    server.use(http.get('*/api/v1/broadcasts', () => HttpResponse.json(body({ items: [item({ status: 'READY' })] }))));
    const error = await fetchPublicBroadcasts(createApiClient(), { keyword: null, page: 1 }).catch((e: unknown) => e);
    expect(isApiError(error) && error.failure.kind).toBe('invalid-response');
  });
});

describe('parsePublicBroadcastPage', () => {
  const parse = (data: unknown, expectedPage = 0) => () => parsePublicBroadcastPage(data, 200, expectedPage);

  it('LIVE·INTERRUPTED 항목과 페이지 정보를 돌려준다', () => {
    const interrupted = item({ id: 11, status: 'INTERRUPTED', interruptedAt: '2026-12-04T10:05:00Z', reconnectDeadlineAt: '2026-12-04T10:08:00Z' });
    expect(parsePublicBroadcastPage(body({ items: [item(), interrupted], totalElements: 2 }), 200, 0)).toEqual({
      items: [item(), interrupted],
      page: 0,
      size: 20,
      totalElements: 2,
      totalPages: 1,
    });
    expect(parsePublicBroadcastPage(body({ items: [], totalElements: 0, totalPages: 0 }), 200, 0).items).toEqual([]);
  });

  it('200이 아니거나 객체가 아니면 형식 오류다', () => {
    expect(() => parsePublicBroadcastPage(body(), 204, 0)).toThrow();
    expect(parse(null)).toThrow();
    expect(parse([])).toThrow();
  });

  it('공개 목록에 나올 수 없는 status·잘못된 항목 필드는 형식 오류다', () => {
    for (const bad of [
      { status: 'READY' },
      { status: 'ENDED' },
      { status: 'live' },
      { id: 0 },
      { id: 1.5 },
      { ownerId: '3' },
      { ownerNickname: null },
      { title: 1 },
    ]) {
      expect(parse(body({ items: [item(bad)] }))).toThrow();
    }
  });

  it('시각은 Backend Instant 형식(UTC `Z`, 소수 초 0~9자리)만 받는다(FE-D043, nullable 필드는 null 허용)', () => {
    for (const bad of [
      { startedAt: null },
      { startedAt: 'not-a-date' },
      { createdAt: '2026-13-40T00:00:00Z' },
      { createdAt: '2026-02-30T00:00:00Z' }, // 없는 날짜
      { startedAt: '2026-12-04T19:00:00+09:00' }, // 오프셋 표기
      { startedAt: '2026-12-04T10:00:00' }, // 시간대 없음
      { interruptedAt: 'x' },
      { reconnectDeadlineAt: 123 },
      { endedAt: '' },
    ]) {
      expect(parse(body({ items: [item(bad)] }))).toThrow();
    }
    expect(parse(body({ items: [item({ startedAt: '2026-12-04T10:00:00.123456Z' })] }))).not.toThrow();
  });

  it('페이지 메타데이터의 명백한 계약 위반은 형식 오류다', () => {
    for (const bad of [
      { page: 1 }, // 요청한 페이지와 다름
      { page: -1 },
      { size: 0 },
      { size: 101 },
      { totalElements: -1 },
      { totalElements: 1.5 },
      { totalPages: 2 }, // ceil(1 / 20) = 1과 다름
      { items: Array.from({ length: 21 }, (_, i) => item({ id: i + 1 })), totalElements: 21, totalPages: 2 }, // size보다 많은 항목
      { items: 'x' },
    ]) {
      expect(parse(body(bad))).toThrow();
    }
  });
});
