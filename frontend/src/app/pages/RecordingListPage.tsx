import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useLayoutEffect, useRef } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router';
import { listPath, readListPage, toListReturnState } from '../../features/recording/recordingPaths';
import { recordingListQuery, type ListResult } from '../../features/recording/recordingQueries';
import { RECORDING_TEXT } from '../../features/recording/recordingText';
import { ReplayList } from '../../features/recording/ReplayList';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { RetryableError } from '../../shared/ui/RetryableError';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';

/**
 * 공개 다시보기 목록(FE-D247, FE-D248). URL의 page가 원본이고 잘못된 값은 replace로 바꾼 뒤에만 조회한다.
 * 조회 중에는 이전 목록을 busy로 남긴다. 방송 목록(FE-D094~FE-D098)과 같은 방식이고 검색만 없다.
 */
export function RecordingListPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const { page, normalized } = readListPage(searchParams);
  const resultsRef = useRef<HTMLDivElement>(null);
  const retryRef = useRef<HTMLButtonElement>(null);
  const focusInResults = useRef(false);
  const list = useQuery({ ...recordingListQuery(apiClient, page), enabled: normalized === null, placeholderData: keepPreviousData, refetchOnMount: true });
  const loading = list.isFetching || list.isPending;
  const failed = !loading && list.isError;
  const shown = failed ? undefined : list.data;

  // 결과 영역에서 포커스를 가진 요소가 사라졌으면 다시 시도 또는 결과 영역으로 옮긴다(FE-D098 (1))
  useLayoutEffect(() => {
    const active = document.activeElement;
    if (!focusInResults.current || (active !== null && active !== document.body)) return;
    (retryRef.current ?? resultsRef.current)?.focus();
  }, [failed, list.dataUpdatedAt, list.errorUpdatedAt]);

  if (normalized !== null) {
    const search = normalized.toString();
    return <Navigate replace to={search === '' ? '/recordings' : `/recordings?${search}`} />;
  }

  const reload = () => void list.refetch();
  return (
    <main className={styles.page}>
      <div className={styles.header}>
        <h1>{RECORDING_TEXT.title}</h1>
        <button type="button" className={formStyles.secondary} onClick={reload}>
          {RECORDING_TEXT.refresh}
        </button>
      </div>
      <p role="status">{loading ? RECORDING_TEXT.loading : shown === undefined ? '' : emptyText(shown)}</p>
      <div
        ref={resultsRef}
        tabIndex={-1}
        onFocus={() => (focusInResults.current = true)}
        onBlur={(event) => {
          const next = event.relatedTarget;
          if (next !== null && !event.currentTarget.contains(next)) focusInResults.current = false;
        }}
      >
        {failed && (
          <RetryableError message={RECORDING_TEXT.loadError} retryLabel={RECORDING_TEXT.retry} onRetry={reload} className={formStyles.secondary} retryRef={retryRef} />
        )}
        {shown !== undefined && <ListView shown={shown} busy={loading} targetPage={page} onPage={(next) => void navigate(listPath(next))} />}
      </div>
    </main>
  );
}

function emptyText({ data }: ListResult): string {
  if (data.items.length > 0) return '';
  return data.totalPages === 0 ? RECORDING_TEXT.empty : RECORDING_TEXT.emptyPage;
}

/** 항목이 비어도 totalPages 안이면 페이지를 옮길 수 있다(FE-D248 (2)). 범위를 벗어났으면 첫 페이지 링크만 둔다. */
function ListView({ shown, busy, targetPage, onPage }: { shown: ListResult; busy: boolean; targetPage: number; onPage: (page: number) => void }) {
  const { page, data } = shown;
  if (page > data.totalPages) {
    if (page === 1) return null;
    return (
      <p>
        <Link to={listPath(1)}>{RECORDING_TEXT.firstPage}</Link>
      </p>
    );
  }
  const atFirst = targetPage <= 1;
  const atLast = targetPage >= data.totalPages;
  return (
    <>
      {data.items.length > 0 && <ReplayList items={data.items} busy={busy} returnState={toListReturnState(page)} />}
      <nav className={styles.pagination} aria-label={RECORDING_TEXT.pagination}>
        <button type="button" className={formStyles.secondary} aria-disabled={atFirst} onClick={() => !atFirst && onPage(targetPage - 1)}>
          {RECORDING_TEXT.prev}
        </button>
        <span>{RECORDING_TEXT.pageStatus(page, data.totalPages)}</span>
        <button type="button" className={formStyles.secondary} aria-disabled={atLast} onClick={() => !atLast && onPage(targetPage + 1)}>
          {RECORDING_TEXT.next}
        </button>
      </nav>
    </>
  );
}
