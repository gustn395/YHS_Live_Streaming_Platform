import type { BroadcastDetail } from './broadcastApi';
import { BROADCAST_TIME_FORMAT, STATUS_BADGE } from './broadcastDisplay';
import styles from './BroadcastList.module.css';
import { BROADCAST_DETAIL_TEXT } from './broadcastText';
import { ReconnectCountdown } from './ReconnectCountdown';

function Time({ label, value }: { label: string; value: string }) {
  return (
    <p className={styles.meta}>
      {label} <time dateTime={value}>{BROADCAST_TIME_FORMAT.format(new Date(value))}</time>
    </p>
  );
}

/**
 * 방송 상세 본문(FE-D101 (4)·(5)). 상태 배지는 목록과 같은 글자·스타일로 구분하고, 시각은 그 상태에 의미 있는 것만 보인다:
 * READY 등록, LIVE 시작, INTERRUPTED 시작·중단·재연결 마감, ENDED 시작·종료. 영상·미디어 연결 영역은 두지 않는다(BC-D013).
 * 응답 검사(parseBroadcastDetail)가 상태별 필수 시각을 보장한다. autoRefresh는 자동 갱신이 살아 있는지(갱신 실패면 false)로, 0초 안내 문구를 고른다.
 */
export function BroadcastDetailBody({ broadcast, autoRefresh }: { broadcast: BroadcastDetail; autoRefresh: boolean }) {
  const { status, startedAt, interruptedAt, reconnectDeadlineAt, endedAt } = broadcast;
  return (
    <>
      <span className={STATUS_BADGE[status]}>{BROADCAST_DETAIL_TEXT.status[status]}</span>
      <p className={styles.meta}>{broadcast.ownerNickname}</p>
      {broadcast.description !== null && <p className={styles.description}>{broadcast.description}</p>}
      {status === 'READY' && <Time label={BROADCAST_DETAIL_TEXT.createdAt} value={broadcast.createdAt} />}
      {startedAt !== null && status !== 'READY' && <Time label={BROADCAST_DETAIL_TEXT.startedAt} value={startedAt} />}
      {status === 'INTERRUPTED' && interruptedAt !== null && <Time label={BROADCAST_DETAIL_TEXT.interruptedAt} value={interruptedAt} />}
      {status === 'INTERRUPTED' && reconnectDeadlineAt !== null && (
        <ReconnectCountdown key={reconnectDeadlineAt} deadline={reconnectDeadlineAt} autoRefresh={autoRefresh} />
      )}
      {status === 'ENDED' && endedAt !== null && <Time label={BROADCAST_DETAIL_TEXT.endedAt} value={endedAt} />}
    </>
  );
}
