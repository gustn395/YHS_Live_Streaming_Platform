import { RetryableError } from '../../shared/ui/RetryableError';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Link, Navigate, useSearchParams } from 'react-router';
import { BroadcastList } from '../../features/broadcast/BroadcastList';
import { BroadcastSearchForm } from '../../features/broadcast/BroadcastSearchForm';
import { fetchPublicBroadcasts, isInvalidListInput, type PublicBroadcastPage } from '../../features/broadcast/broadcastApi';
import { BROADCAST_TEXT } from '../../features/broadcast/broadcastText';
import { readListQuery, toListReturnState, toSearchParams, type ListQuery } from '../../features/broadcast/listQuery';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';

type Outcome = { kind: 'loaded'; data: PublicBroadcastPage } | { kind: 'error' } | { kind: 'invalidInput' };
/** 화면에 보이는 목록과 그 목록을 받은 조건. 조회 중에는 마지막 성공 응답을 그대로 둔다(FE-D098 (1)). */
interface Shown {
  query: ListQuery;
  data: PublicBroadcastPage;
}

const toPath = (params: URLSearchParams) => {
  const search = params.toString();
  return search === '' ? '/broadcasts' : `/broadcasts?${search}`;
};

/**
 * 공개 방송 목록(FE-D093~FE-D096, FE-D098). URL 쿼리가 조회 조건의 원본이고, 잘못된 값은 replace로 정규화한 뒤에만 조회한다.
 * 결과는 요청 키(조건 + 다시 조회 횟수)와 함께 두어, 키가 다른 늦은 응답·실패는 화면에 반영하지 않는다. 바뀐 조건의 이전 요청은 abort한다.
 * 조회 중에는 마지막 성공 응답의 목록·페이지 표시를 busy로 남겨 누른 버튼의 포커스를 지키고, 실패하면 그 목록을 지우고 포커스를 다시 시도로 옮긴다.
 */
export function BroadcastListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { query, normalized } = readListQuery(searchParams);
  const [reloadCount, setReloadCount] = useState(0);
  const [result, setResult] = useState<{ key: string; outcome: Outcome } | null>(null);
  const [lastLoaded, setLastLoaded] = useState<Shown | null>(null);
  const resultsRef = useRef<HTMLDivElement>(null);
  const retryRef = useRef<HTMLButtonElement>(null);
  const focusInResults = useRef(false);
  const { keyword, page } = query;
  const queryKey = toSearchParams(query).toString();
  const requestKey = `${queryKey}#${reloadCount}`;
  const needsNormalize = normalized !== null;

  useEffect(() => {
    if (needsNormalize) return;
    const controller = new AbortController();
    const settle = (outcome: Outcome) => {
      if (controller.signal.aborted) return;
      setResult({ key: requestKey, outcome });
      if (outcome.kind === 'loaded') setLastLoaded({ query: { keyword, page }, data: outcome.data });
    };
    fetchPublicBroadcasts(apiClient, { keyword, page }, controller.signal).then(
      (data) => settle({ kind: 'loaded', data }),
      (error: unknown) => settle(isInvalidListInput(error) ? { kind: 'invalidInput' } : { kind: 'error' }),
    );
    return () => controller.abort();
  }, [needsNormalize, keyword, page, requestKey]);

  const outcome = result?.key === requestKey ? result.outcome : null;

  // 결과 영역 안에서 포커스를 가진 요소가 사라졌으면(목록→오류·빈 결과) 다시 시도 또는 결과 영역으로 옮긴다(FE-D098 (1))
  useLayoutEffect(() => {
    const box = resultsRef.current;
    const active = document.activeElement;
    if (box === null || !focusInResults.current || (active !== null && active !== document.body)) return;
    (retryRef.current ?? box).focus();
  }, [outcome]);

  if (normalized !== null) return <Navigate replace to={toPath(normalized)} />;

  const loading = outcome === null;
  const shown: Shown | null = outcome?.kind === 'loaded' ? { query, data: outcome.data } : loading ? lastLoaded : null;
  const reload = () => setReloadCount((count) => count + 1);
  const search = (nextKeyword: string | null) => {
    const next = toSearchParams({ keyword: nextKeyword, page: 1 });
    if (next.toString() === queryKey) reload();
    else setSearchParams(next);
  };
  const goTo = (nextPage: number) => setSearchParams(toSearchParams({ keyword, page: nextPage }));
  // 조회 중이면 로딩 문구, 받은 결과가 비었으면 빈 결과 안내. 빈 결과 문장은 이 영역에만 두어 한 번만 보이고 한 번만 읽힌다(FE-D028)
  const statusText = loading ? BROADCAST_TEXT.loading : outcome.kind === 'loaded' ? (emptyText({ query, data: outcome.data }) ?? '') : '';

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
        {shown !== null && <ListResult shown={shown} busy={loading} targetPage={page} onPage={goTo} />}
      </div>
    </main>
  );
}

/** 빈 결과 안내 문구. 결과가 있으면 null. */
function emptyText({ query, data }: Shown): string | null {
  if (data.items.length > 0) return null;
  if (query.page > 1) return BROADCAST_TEXT.pageOutOfRange;
  return query.keyword === null ? BROADCAST_TEXT.emptyAll : BROADCAST_TEXT.emptySearch;
}

/**
 * 목록과 페이지 이동. 표시(`n / N`·빈 결과 문구)는 화면에 보이는 응답 기준, 이동은 URL의 현재 페이지 기준이라 응답 전 연속 이동도 이어진다.
 * 끝 버튼은 disabled가 아니라 aria-disabled로 둔다. disabled로 바꾸면 방금 누른 버튼의 포커스가 사라진다(FE-D098 (1)).
 * 빈 결과 문장은 status 영역이 보이고 알리므로 여기서는 범위 밖일 때의 1페이지 링크만 보인다.
 */
function ListResult({ shown, busy, targetPage, onPage }: { shown: Shown; busy: boolean; targetPage: number; onPage: (page: number) => void }) {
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
