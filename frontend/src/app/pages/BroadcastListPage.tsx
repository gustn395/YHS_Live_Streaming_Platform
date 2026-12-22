import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { RetryableError } from '../../shared/ui/RetryableError';
import { useLayoutEffect, useRef } from 'react';
import { Link, Navigate, useSearchParams } from 'react-router';
import { BroadcastList } from '../../features/broadcast/BroadcastList';
import { BroadcastSearchForm } from '../../features/broadcast/BroadcastSearchForm';
import { isInvalidListInput } from '../../features/broadcast/broadcastApi';
import { broadcastListQuery, type ListResult } from '../../features/broadcast/broadcastQueries';
import { BROADCAST_TEXT } from '../../features/broadcast/broadcastText';
import { readListQuery, toListReturnState, toSearchParams } from '../../features/broadcast/listQuery';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';

type Outcome = { kind: 'loaded'; data: ListResult } | { kind: 'error' } | { kind: 'invalidInput' };

const toPath = (params: URLSearchParams) => {
  const search = params.toString();
  return search === '' ? '/broadcasts' : `/broadcasts?${search}`;
};

/**
 * 공개 방송 목록(FE-D093~FE-D096, FE-D098). URL 쿼리가 조회 조건의 원본이고, 잘못된 값은 replace로 정규화한 뒤에만 조회한다.
 * 조회·캐시는 TanStack Query가 맡는다(RF-D023): 조건마다 key가 다르고, 바뀐 조건의 이전 요청은 취소되며 그 늦은 응답·실패는 반영하지 않는다.
 * 같은 조건 다시 조회는 진행 중 요청을 취소하고 새로 보낸다. 다시 들어오면 받아 둔 목록을 busy로 바로 보이고 1회 다시 조회한다.
 * 조회 중에는 마지막 성공 응답의 목록·페이지 표시를 busy로 남겨 누른 버튼의 포커스를 지키고, 실패하면 그 목록을 지우고 포커스를 다시 시도로 옮긴다.
 */
export function BroadcastListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { query, normalized } = readListQuery(searchParams);
  const resultsRef = useRef<HTMLDivElement>(null);
  const retryRef = useRef<HTMLButtonElement>(null);
  const focusInResults = useRef(false);
  const { keyword, page } = query;
  const queryKey = toSearchParams(query).toString();
  const list = useQuery({
    ...broadcastListQuery(apiClient, { keyword, page }),
    enabled: normalized === null,
    placeholderData: keepPreviousData,
    // 이 화면의 조회 시점: 처음·다시 들어올 때(받아 둔 목록은 busy로 보이고 다시 조회, DQ1)와 조건이 바뀔 때(key가 바뀌면 조회). 앱 기본값은 끔
    refetchOnMount: true,
  });

  const loading = list.isFetching || list.isPending;
  const outcome: Outcome | null = loading
    ? null
    : list.isError
      ? isInvalidListInput(list.error)
        ? { kind: 'invalidInput' }
        : { kind: 'error' }
      : { kind: 'loaded', data: list.data };

  // 결과 영역 안에서 포커스를 가진 요소가 사라졌으면(목록→오류·빈 결과) 다시 시도 또는 결과 영역으로 옮긴다(FE-D098 (1))
  useLayoutEffect(() => {
    const box = resultsRef.current;
    const active = document.activeElement;
    if (box === null || !focusInResults.current || (active !== null && active !== document.body)) return;
    (retryRef.current ?? box).focus();
  }, [outcome?.kind, list.dataUpdatedAt, list.errorUpdatedAt]);

  if (normalized !== null) return <Navigate replace to={toPath(normalized)} />;

  const shown: ListResult | null = outcome?.kind === 'loaded' ? outcome.data : loading ? (list.data ?? null) : null;
  const reload = () => void list.refetch();
  const search = (nextKeyword: string | null) => {
    const next = toSearchParams({ keyword: nextKeyword, page: 1 });
    if (next.toString() === queryKey) reload();
    else setSearchParams(next);
  };
  const goTo = (nextPage: number) => setSearchParams(toSearchParams({ keyword, page: nextPage }));
  // 조회 중이면 로딩 문구, 받은 결과가 비었으면 빈 결과 안내. 빈 결과 문장은 이 영역에만 두어 한 번만 보이고 한 번만 읽힌다(FE-D028)
  const statusText = loading ? BROADCAST_TEXT.loading : outcome?.kind === 'loaded' ? (emptyText(outcome.data) ?? '') : '';

  return (
    <main className={styles.page}>
      <div className={styles.header}>
        <h1>{BROADCAST_TEXT.title}</h1>
        <button type="button" className={formStyles.secondary} onClick={reload}>
          {BROADCAST_TEXT.refresh}
        </button>
      </div>
      <BroadcastSearchForm key={keyword ?? ''} initialKeyword={keyword} serverInvalid={outcome?.kind === 'invalidInput'} onSearch={search} />
      {/* live region은 미리 DOM에 두고 문구만 바꾼다(삽입과 동시에 채운 영역은 낭독되지 않을 수 있음) */}
      <p role="status">{statusText}</p>
      <div
        ref={resultsRef}
        tabIndex={-1}
        onFocus={() => (focusInResults.current = true)}
        onBlur={(event) => {
          const next = event.relatedTarget;
          if (next !== null && !event.currentTarget.contains(next)) focusInResults.current = false;
        }}
      >
        {outcome?.kind === 'error' && (
          <RetryableError
            message={BROADCAST_TEXT.loadError}
            retryLabel={BROADCAST_TEXT.retry}
            onRetry={reload}
            className={formStyles.secondary}
            retryRef={retryRef}
          />
        )}
        {shown !== null && <ListResultView shown={shown} busy={loading} targetPage={page} onPage={goTo} />}
      </div>
    </main>
  );
}

/** 빈 결과 안내 문구. 결과가 있으면 null. */
function emptyText({ query, data }: ListResult): string | null {
  if (data.items.length > 0) return null;
  if (query.page > 1) return BROADCAST_TEXT.pageOutOfRange;
  return query.keyword === null ? BROADCAST_TEXT.emptyAll : BROADCAST_TEXT.emptySearch;
}

/**
 * 목록과 페이지 이동. 표시(`n / N`·빈 결과 문구)는 화면에 보이는 응답 기준, 이동은 URL의 현재 페이지 기준이라 응답 전 연속 이동도 이어진다.
 * 끝 버튼은 disabled가 아니라 aria-disabled로 둔다. disabled로 바꾸면 방금 누른 버튼의 포커스가 사라진다(FE-D098 (1)).
 * 빈 결과 문장은 status 영역이 보이고 알리므로 여기서는 범위 밖일 때의 1페이지 링크만 보인다.
 */
function ListResultView({ shown, busy, targetPage, onPage }: { shown: ListResult; busy: boolean; targetPage: number; onPage: (page: number) => void }) {
  const { query, data } = shown;
  if (data.items.length === 0) {
    if (query.page === 1) return null;
    return (
      <p>
        <Link to={toPath(toSearchParams({ keyword: query.keyword, page: 1 }))}>{BROADCAST_TEXT.firstPage}</Link>
      </p>
    );
  }
  const atFirst = targetPage <= 1;
  const atLast = targetPage >= data.totalPages;
  return (
    <>
      <BroadcastList items={data.items} busy={busy} returnState={toListReturnState(query)} />
      <nav className={styles.pagination} aria-label={BROADCAST_TEXT.pagination}>
        <button type="button" className={formStyles.secondary} aria-disabled={atFirst} onClick={() => !atFirst && onPage(targetPage - 1)}>
          {BROADCAST_TEXT.prev}
        </button>
        <span>{BROADCAST_TEXT.pageStatus(query.page, data.totalPages)}</span>
        <button type="button" className={formStyles.secondary} aria-disabled={atLast} onClick={() => !atLast && onPage(targetPage + 1)}>
          {BROADCAST_TEXT.next}
        </button>
      </nav>
    </>
  );
}
