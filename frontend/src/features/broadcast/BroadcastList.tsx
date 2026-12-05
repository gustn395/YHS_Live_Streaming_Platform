import { Link } from 'react-router';
import type { PublicBroadcast } from './broadcastApi';
import { BROADCAST_TIME_FORMAT, STATUS_BADGE } from './broadcastDisplay';
import styles from './BroadcastList.module.css';
import { BROADCAST_TEXT } from './broadcastText';
import type { ListReturnState } from './listQuery';

/**
 * 공개 방송 목록 항목(FE-D095 (1)). 순서는 서버 응답 그대로이고 다음 조회 중에는 busy로 표시한다(FE-D098 (1)).
 * 제목은 상세 링크이며, 상세의 목록 복귀가 지금 검색 조건으로 돌아오도록 returnState를 history state로 넘긴다(FE-D101 (3)).
 */
export function BroadcastList({ items, busy = false, returnState }: { items: PublicBroadcast[]; busy?: boolean; returnState?: ListReturnState }) {
  return (
    <ul className={styles.list} aria-busy={busy || undefined}>
      {items.map((broadcast) => (
        <li key={broadcast.id} className={styles.item}>
          <span className={STATUS_BADGE[broadcast.status]}>{BROADCAST_TEXT.status[broadcast.status]}</span>
          <strong className={styles.title}>
            <Link to={`/broadcasts/${broadcast.id}`} state={returnState}>
              {broadcast.title}
            </Link>
          </strong>
          <span className={styles.meta}>{broadcast.ownerNickname}</span>
          <span className={styles.meta}>
            {BROADCAST_TEXT.startedAt} <time dateTime={broadcast.startedAt}>{BROADCAST_TIME_FORMAT.format(new Date(broadcast.startedAt))}</time>
          </span>
        </li>
      ))}
    </ul>
  );
}
