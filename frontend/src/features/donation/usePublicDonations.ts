import { useInfiniteQuery, useQuery, useQueryClient, type QueryKey } from '@tanstack/react-query';
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isBroadcastNotFound } from '../broadcast';
import { donationListQuery, donationSummaryQuery } from './donationQueries';
import { subscribeDonationCompleted } from './donationSignal';
import type { DonationSummary, PublicDonation } from './publicDonationApi';

/** refresh는 첫 조회와 갱신, more는 더 보기다. */
type Kind = 'refresh' | 'more';

interface FetchState {
  running: Kind | null;
  /** 이 화면에서 한 번이라도 받았다. 이전 방문의 캐시는 보이지 않는다(FE-D226 (5)). */
  loaded: boolean;
  /** 마지막 refresh가 실패했다. 더 보기가 성공해도 남는다. */
  failed: boolean;
  moreFailed: boolean;
}

/**
 * API 하나의 조회 진행. 목록과 합계가 따로 하나씩 가져 서로 영향을 주지 않는다(FE-D228 (1)).
 *
 * - 마운트할 때 한 번 조회하고, 그 뒤에는 부를 때만 조회한다. 실패해도 자동으로 다시 조회하지 않는다.
 * - refresh는 진행 중인 more를 취소하고 대신한다. refresh 중에는 more와 수동 refresh를 겹쳐 보내지 않는다.
 * - refresh 중에 온 신호는 그 조회가 끝난 뒤 한 번으로 합친다(FE-D227 (4)).
 * - 취소했거나 화면을 떠난 조회의 늦은 결과는 버린다.
 */
function useFetchState(queryKey: QueryKey, send: (kind: Kind) => Promise<unknown>, onBroadcastNotFound: () => void) {
  const queryClient = useQueryClient();
  const [state, setState] = useState<FetchState>({ running: 'refresh', loaded: false, failed: false, moreFailed: false });
  /** 지금 반영할 조회. 객체가 조회의 신원이다. */
  const active = useRef<{ kind: Kind } | null>(null);
  /** 진행 중인 refresh가 끝나면 한 번 더 조회한다. */
  const refreshAgain = useRef(false);

  const cancel = () => {
    active.current = null;
    refreshAgain.current = false;
    void queryClient.cancelQueries({ queryKey, exact: true });
  };
  const start = (kind: Kind) => {
    const current = { kind };
    active.current = current;
    setState((s) => ({ ...s, running: kind }));
    const settle = (change: Partial<FetchState>) => {
      active.current = null;
      setState((s) => ({ ...s, ...change, running: null }));
      if (!refreshAgain.current) return;
      refreshAgain.current = false;
      start('refresh');
    };
    send(kind).then(
      () => {
        if (active.current !== current) return;
        settle(kind === 'refresh' ? { loaded: true, failed: false, moreFailed: false } : { moreFailed: false });
      },
      (error: unknown) => {
        if (active.current !== current) return;
        const notFound = isBroadcastNotFound(error);
        if (notFound) refreshAgain.current = false;
        settle(kind === 'refresh' ? { failed: true } : { moreFailed: true });
        if (notFound) onBroadcastNotFound();
      },
    );
  };
  const refresh = () => {
    if (active.current?.kind === 'refresh') return;
    if (active.current !== null) cancel();
    start('refresh');
  };
  const refreshOnSignal = () => {
    if (active.current?.kind === 'refresh') refreshAgain.current = true;
    else refresh();
  };
  const more = () => {
    if (active.current === null) start('more');
  };

  const onMount = useEffectEvent(() => start('refresh'));
  const onUnmount = useEffectEvent(cancel);
  useEffect(() => {
    onMount();
    return () => onUnmount();
  }, []);
  return { ...state, refresh, refreshOnSignal, more };
}

export interface PublicDonationsView {
  list: {
    /** 펼친 후원. 받은 적이 없으면 null이다. */
    items: PublicDonation[] | null;
    hasMore: boolean;
    running: Kind | null;
    failed: boolean;
    moreFailed: boolean;
    retry: () => void;
    more: () => void;
  };
  summary: { value: DonationSummary | null; running: boolean; failed: boolean; retry: () => void };
  /** 목록 첫 페이지와 합계를 다시 조회한다. */
  refresh: () => void;
}

/** 공개 후원 목록·합계(FE-D226~FE-D229). 방송이 바뀌면 화면이 key로 새로 마운트해 쓴다. 값은 Query 캐시에만 둔다. */
export function usePublicDonations(client: ApiClient, broadcastId: number, onBroadcastNotFound: () => void): PublicDonationsView {
  const queryClient = useQueryClient();
  const listQuery = donationListQuery(client, broadcastId);
  const summaryQuery = donationSummaryQuery(client, broadcastId);
  const { data: pages, hasNextPage, fetchNextPage } = useInfiniteQuery({ ...listQuery, enabled: false });
  const { data: summaryData } = useQuery({ ...summaryQuery, enabled: false });

  // pages: 1이면 펼친 페이지 수와 관계없이 첫 페이지만 요청하고, 성공했을 때만 캐시를 그 한 페이지로 바꾼다
  // (@tanstack/query-core 5.108.6 기준, 버전을 올리면 다시 확인)
  const list = useFetchState(
    listQuery.queryKey,
    (kind) => (kind === 'more' ? fetchNextPage({ throwOnError: true }) : queryClient.infiniteQuery({ ...listQuery, pages: 1 })),
    onBroadcastNotFound,
  );
  const summary = useFetchState(summaryQuery.queryKey, () => queryClient.query(summaryQuery), onBroadcastNotFound);

  const onCompleted = useEffectEvent(() => {
    list.refreshOnSignal();
    summary.refreshOnSignal();
  });
  useEffect(() => subscribeDonationCompleted(broadcastId, () => onCompleted()), [broadcastId]);

  return {
    list: {
      items: list.loaded && pages !== undefined ? pages.pages.flatMap(({ items }) => items) : null,
      hasMore: list.loaded && hasNextPage,
      running: list.running,
      failed: list.failed,
      moreFailed: list.moreFailed,
      retry: list.refresh,
      more: list.more,
    },
    summary: {
      value: summary.loaded ? (summaryData ?? null) : null,
      running: summary.running !== null,
      failed: summary.failed,
      retry: summary.refresh,
    },
    refresh: () => {
      list.refresh();
      summary.refresh();
    },
  };
}
