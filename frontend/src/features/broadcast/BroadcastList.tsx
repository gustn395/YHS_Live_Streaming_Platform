import type { PublicBroadcast } from './broadcastApi';
import styles from './BroadcastList.module.css';
import { BROADCAST_TEXT } from './broadcastText';

/** 시작 시각은 브라우저 시간대의 날짜와 시:분으로 보인다. 원본 값은 `<time dateTime>`에 둔다(④ 설계 세부 2). */
const TIME_FORMAT = new Intl.DateTimeFormat('ko-KR', { year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' });

/** 공개 방송 목록 항목(FE-D095 (1)). 순서는 서버 응답 그대로이고 상세 링크는 BC-FE-02에서 더한다. 다음 조회 중에는 busy로 표시한다(FE-D098 (1)). */
export function BroadcastList({ items, busy = false }: { items: PublicBroadcast[]; busy?: boolean }) {
  return (
    <ul className={styles.list} aria-busy={busy || undefined}>
      {items.map((broadcast) => (
        <li key={broadcast.id} className={styles.item}>
          <span className={broadcast.status === 'LIVE' ? styles.badgeLive : styles.badgeInterrupted}>{BROADCAST_TEXT.status[broadcast.status]}</span>
          <strong className={styles.title}>{broadcast.title}</strong>
          <span className={styles.meta}>{broadcast.ownerNickname}</span>
          <span className={styles.meta}>
            {BROADCAST_TEXT.startedAt} <time dateTime={broadcast.startedAt}>{TIME_FORMAT.format(new Date(broadcast.startedAt))}</time>
          </span>
        </li>
      ))}
    </ul>
  );
}
