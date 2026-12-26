import { useLayoutEffect, useRef } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { RetryableError } from '../../shared/ui/RetryableError';
import { BROADCAST_TIME_FORMAT, type BroadcastStatus } from '../broadcast';
import styles from './DonationSection.module.css';
import { DONATION_TEXT } from './donationText';
import type { PublicDonation } from './publicDonationApi';
import { usePublicDonations } from './usePublicDonations';

const T = DONATION_TEXT.history;

/** 닉네임과 메시지는 사용자가 쓴 값이다. React 텍스트로만 넣고, 글 방향 문자가 주변 표시를 바꾸지 않게 격리한다(FE-D225 (5)). */
function DonationItem({ donation: { donorNickname, amount, message, completedAt } }: { donation: PublicDonation }) {
  return (
    <li className={styles.item}>
      <p className={styles.meta}>
        <bdi className={styles.nickname}>{donorNickname}</bdi> <strong className={styles.amount}>{T.amount(amount)}</strong>{' '}
        <time dateTime={completedAt}>{BROADCAST_TIME_FORMAT.format(new Date(completedAt))}</time>
      </p>
      {message !== null && (
        <p className={styles.message} dir="auto" data-part="message">
          {message}
        </p>
      )}
    </li>
  );
}

interface Props {
  client: ApiClient;
  broadcastId: number;
  /** 조회에 방송 없음(404)이 왔다. 방송 삭제를 확정하고 화면을 바꾸는 것은 상위 화면이다(FE-D228 (5)). */
  onBroadcastNotFound: () => void;
}

function DonationHistory({ client, broadcastId, onBroadcastNotFound }: Props) {
  const { list, summary, refresh } = usePublicDonations(client, broadcastId, onBroadcastNotFound);
  const { items } = list;
  const sectionRef = useRef<HTMLElement>(null);
  /** 이 영역에서 지금 포커스를 가진 요소. */
  const focused = useRef<Element | null>(null);

  // 누른 버튼이 응답 뒤 사라졌으면 포커스를 이 영역으로 옮긴다(FE-D098 (1)). 사용자가 스스로 떠난 포커스는 되찾지 않는다
  useLayoutEffect(() => {
    if (focused.current === null || focused.current.isConnected) return;
    focused.current = null;
    if (document.activeElement === document.body) sectionRef.current?.focus({ preventScroll: true });
  });

  const refreshing = list.running === 'refresh' && summary.running;
  return (
    <section
      ref={sectionRef}
      tabIndex={-1}
      className={styles.section}
      aria-label={T.title}
      onFocus={(event) => {
        focused.current = event.target;
      }}
      onBlur={() => {
        focused.current = null;
      }}
    >
      <div className={styles.header}>
        <h2 className={styles.title}>{T.title}</h2>
        <button type="button" className={styles.button} aria-disabled={refreshing} onClick={refresh}>
          {T.refresh}
        </button>
      </div>
      {summary.value !== null && <p className={styles.summary}>{T.summary(summary.value.totalAmount, summary.value.donationCount)}</p>}
      {summary.failed && (
        <RetryableError
          message={summary.value === null ? T.summaryError : T.summaryStale}
          retryLabel={T.summaryRetry}
          onRetry={summary.retry}
          className={styles.button}
          busy={summary.running}
        />
      )}
      {/* live region은 미리 DOM에 두고 문구만 바꾼다 */}
      <p role="status" className={styles.notice}>
        {summary.running && `${T.summaryLoading} `}
        {list.running !== null ? T.loading : items?.length === 0 && T.empty}
      </p>
      {list.failed && (
        <RetryableError
          message={items === null ? T.loadError : T.stale}
          retryLabel={T.retry}
          onRetry={list.retry}
          className={styles.button}
          busy={list.running === 'refresh'}
        />
      )}
      {items !== null && items.length > 0 && (
        <ul className={styles.list} aria-busy={list.running !== null || undefined}>
          {items.map((donation) => (
            <DonationItem key={donation.donationId} donation={donation} />
          ))}
        </ul>
      )}
      {list.hasMore && (
        <div className={styles.more}>
          {list.moreFailed && <p role="alert">{T.moreError}</p>}
          <button type="button" className={styles.button} aria-disabled={list.running !== null} onClick={list.more}>
            {list.moreFailed ? T.moreRetry : T.more}
          </button>
        </div>
      )}
    </section>
  );
}

/** 방송 상세의 공개 후원 내역·합계(FE-D225). READY에는 후원이 없어 요청하지 않고 보이지 않는다. */
export function DonationSection({ status, ...props }: Props & { status: BroadcastStatus }) {
  return status === 'READY' ? null : <DonationHistory {...props} />;
}
