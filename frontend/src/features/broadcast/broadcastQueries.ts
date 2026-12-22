import { queryOptions, type QueryClient } from '@tanstack/react-query';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchBroadcastDetail, fetchPublicBroadcasts, type BroadcastDetail, type PublicBroadcastPage } from './broadcastApi';
import type { ListQuery } from './listQuery';

/**
 * broadcast Query Key(RF-D023 (4)). 첫 요소는 모듈 이름이다. 목록은 정규화된 조회 조건(readListQuery)만 담는다.
 * 다른 feature가 쓰지 않으므로 공개 진입점에서 내보내지 않는다.
 */
export const broadcastKeys = {
  list: ({ keyword, page }: ListQuery) => ['broadcast', 'list', { keyword, page }] as const,
  detail: (id: number) => ['broadcast', 'detail', id] as const,
};

const NOT_FOUND = Symbol('broadcastDetailNotFound');

/**
 * 서버가 확정한 방송 부재(404 `BROADCAST_NOT_FOUND`, 채팅 `BROADCAST_DELETED`)를 상세 캐시에 남기는 표시(RF-D023 (2)·DQ5).
 * 없는 방송과 삭제된 방송을 구분하지 않는다(BC-D026, FE-D104 (1)). 상세 Query 안에서만 쓴다.
 */
export interface NotFoundDetail {
  readonly [NOT_FOUND]: true;
}

/** 상세 캐시 값. 서버 응답 또는 서버가 확정한 부재 표시다. */
export type DetailCache = BroadcastDetail | NotFoundDetail;

/** 표시마다 새 객체다. 이전 방문에 남은 표시와 지금 화면에서 받은 표시를 객체로 구분한다. */
export const notFoundDetail = (): NotFoundDetail => ({ [NOT_FOUND]: true });

export const isDetailNotFound = (value: DetailCache | undefined): value is NotFoundDetail =>
  typeof value === 'object' && value !== null && NOT_FOUND in value;

/** 목록 캐시 값. 응답과 그 응답을 받은 조건을 함께 둔다(조회 중에 이전 조건의 목록을 보일 때 표시 기준). */
export interface ListResult {
  query: ListQuery;
  data: PublicBroadcastPage;
}

export const broadcastListQuery = (client: ApiClient, query: ListQuery) =>
  queryOptions({
    queryKey: broadcastKeys.list(query),
    queryFn: async ({ signal }): Promise<ListResult> => ({ query, data: await fetchPublicBroadcasts(client, query, signal) }),
  });

export const broadcastDetailQuery = (client: ApiClient, id: number) =>
  queryOptions<DetailCache>({
    queryKey: broadcastKeys.detail(id),
    queryFn: ({ signal }) => fetchBroadcastDetail(client, id, signal),
    // 응답마다 새 객체로 둔다. 조율 Hook이 객체로 "이번에 받은 응답"과 "복원된 이전 값"·"이전 방문의 표시"를 구분한다
    structuralSharing: false,
  });

/**
 * 상세를 새로 조회한다. 같은 key의 요청이 진행 중이고 받아 둔 값이 있으면 그 요청을 조용히 취소하고 새 요청으로 바꾼다(`cancelRefetch`).
 * 그 요청을 기다리던 다른 소비자도 새 요청의 결과(실패 포함)를 받는다. 받아 둔 값이 없으면 진행 중 요청을 함께 쓴다.
 * `fetchQuery`는 `cancelRefetch`를 받지 않아 캐시의 Query를 직접 부른다(@tanstack/query-core 5.108.6 기준, 버전을 올리면 다시 확인).
 */
export function fetchFreshDetail(queryClient: QueryClient, client: ApiClient, id: number): Promise<DetailCache> {
  const defaulted = queryClient.defaultQueryOptions(broadcastDetailQuery(client, id));
  return queryClient.getQueryCache().build(queryClient, defaulted).fetch(defaulted, { cancelRefetch: true });
}
