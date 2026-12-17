import { useLayoutEffect, useRef } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { BROADCAST_TIME_FORMAT } from '../broadcast/broadcastDisplay';
import type { Comment, CommentPage } from './commentApi';
import styles from './CommentSection.module.css';
import { COMMENT_TEXT } from './commentText';
import { useCommentList } from './useCommentList';

function Time({ value }: { value: string }) {
  return <time dateTime={value}>{BROADCAST_TIME_FORMAT.format(new Date(value))}</time>;
}

/** 본문과 닉네임은 사용자가 쓴 값이다. React 텍스트로만 넣어 HTML로 해석하지 않고, 글 방향 문자가 주변 표시를 바꾸지 않게 격리한다(FE-D179). */
function CommentItem({ comment }: { comment: Comment }) {
  return (
    <li className={styles.item}>
      <p className={styles.meta}>
        <bdi className={styles.nickname}>{comment.authorNickname}</bdi> <Time value={comment.createdAt} />
        {comment.updatedAt !== comment.createdAt && (
          <>
            {' '}
            ({COMMENT_TEXT.edited} <Time value={comment.updatedAt} />)
          </>
        )}
      </p>
      <p className={styles.content} dir="auto" data-part="content">
        {comment.content}
      </p>
    </li>
  );
}

/** 빈 결과 안내 문구. 댓글이 있으면 빈 문자열. page는 0부터다. */
function emptyText({ items, page }: CommentPage): string {
  if (items.length > 0) return '';
  return page > 0 ? COMMENT_TEXT.pageOutOfRange : COMMENT_TEXT.empty;
}

export interface CommentSectionProps {
  client: ApiClient;
  broadcastId: number;
  /** 댓글 조회가 방송 없음(404 `BROADCAST_NOT_FOUND`)을 받았다. 방송 삭제 확정과 화면 전환은 상위 화면이 한다(FE-D178). */
  onBroadcastNotFound: () => void;
}

/**
 * 방송 상세의 공개 댓글 영역(FE-D176~FE-D179). 조회 중 표시·페이지 이동·오류·포커스는 방송 목록과 같은 방식이다(FE-D094, FE-D096, FE-D098).
 * 표시는 화면에 보이는 응답 기준, 이동은 요청한 페이지 기준이라 응답 전 연속 이동도 이어진다.
 */
export function CommentSection({ client, broadcastId, onBroadcastNotFound }: CommentSectionProps) {
  const { targetPage, loading, failed, shown, goTo, reload } = useCommentList(client, broadcastId, onBroadcastNotFound);
  const resultsRef = useRef<HTMLDivElement>(null);
  const retryRef = useRef<HTMLButtonElement>(null);
  const focusInResults = useRef(false);

  // 결과 영역 안에서 포커스를 가진 요소가 사라졌으면 다시 시도 또는 결과 영역으로 옮긴다(FE-D098 (1))
  useLayoutEffect(() => {
    const active = document.activeElement;
    if (!focusInResults.current || (active !== null && active !== document.body)) return;
    (retryRef.current ?? resultsRef.current)?.focus();
  }, [loading, shown]);

  const atFirst = targetPage <= 1;
  const atLast = shown !== null && targetPage >= shown.totalPages;
  return (
    <section className={styles.section} aria-label={COMMENT_TEXT.title}>
      <div className={styles.header}>
        <h2 className={styles.title}>
          {COMMENT_TEXT.title} {shown !== null && <span className={styles.count}>{shown.totalElements}</span>}
        </h2>
        <button type="button" className={styles.button} onClick={reload}>
          {COMMENT_TEXT.refresh}
        </button>
      </div>
      {/* live region은 미리 DOM에 두고 문구만 바꾼다 */}
      <p role="status" className={styles.notice}>
        {loading ? COMMENT_TEXT.loading : shown !== null && emptyText(shown)}
      </p>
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
          <div role="alert">
            <p>{COMMENT_TEXT.loadError}</p>
            <button ref={retryRef} type="button" className={styles.button} onClick={reload}>
              {COMMENT_TEXT.retry}
            </button>
          </div>
        )}
        {shown !== null && shown.items.length > 0 && (
          <>
            <ul className={styles.list} aria-busy={loading || undefined}>
              {shown.items.map((comment) => (
                <CommentItem key={comment.id} comment={comment} />
              ))}
            </ul>
            <nav className={styles.pagination} aria-label={COMMENT_TEXT.pagination}>
              <button type="button" className={styles.button} aria-disabled={atFirst} onClick={() => !atFirst && goTo(targetPage - 1)}>
                {COMMENT_TEXT.prev}
              </button>
              {/* 전체 수가 잠시 목록보다 적을 수 있다(CM-D014 (4)). 전체 페이지를 현재 페이지보다 작게 보이지 않는다 */}
              <span>{COMMENT_TEXT.pageStatus(shown.page + 1, Math.max(shown.totalPages, shown.page + 1))}</span>
              <button type="button" className={styles.button} aria-disabled={atLast} onClick={() => !atLast && goTo(targetPage + 1)}>
                {COMMENT_TEXT.next}
              </button>
            </nav>
          </>
        )}
        {shown !== null && shown.items.length === 0 && shown.page > 0 && (
          <button type="button" className={styles.button} onClick={() => goTo(1)}>
            {COMMENT_TEXT.firstPage}
          </button>
        )}
      </div>
    </section>
  );
}
