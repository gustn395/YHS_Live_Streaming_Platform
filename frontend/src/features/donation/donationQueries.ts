import { infiniteQueryOptions, queryOptions } from '@tanstack/react-query';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchDonationSummary, fetchPublicDonations } from './publicDonationApi';

/** 공개 후원 Query Key(FE-D229). 주문·승인 조회는 Query를 쓰지 않는다. */
export const donationKeys = {
  list: (broadcastId: number) => ['donation', 'list', broadcastId] as const,
  summary: (broadcastId: number) => ['donation', 'summary', broadcastId] as const,
};

/** 펼친 페이지를 한 캐시에 순서대로 둔다. 다음 커서가 null이면 끝이다. */
export const donationListQuery = (client: ApiClient, broadcastId: number) =>
  infiniteQueryOptions({
    queryKey: donationKeys.list(broadcastId),
    queryFn: ({ pageParam, signal }) => fetchPublicDonations(client, broadcastId, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: ({ nextCursor }) => nextCursor,
  });

export const donationSummaryQuery = (client: ApiClient, broadcastId: number) =>
  queryOptions({
    queryKey: donationKeys.summary(broadcastId),
    queryFn: ({ signal }) => fetchDonationSummary(client, broadcastId, signal),
  });
