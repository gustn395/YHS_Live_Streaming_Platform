import type { BroadcastStatus } from './broadcastApi';
import styles from './BroadcastList.module.css';

/** 방송 시각은 목록·상세 모두 브라우저 시간대의 날짜와 시:분으로 보인다. 원본 값은 `<time dateTime>`에 둔다(④ 설계 세부 2). */
export const BROADCAST_TIME_FORMAT = new Intl.DateTimeFormat('ko-KR', { year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' });

/** 상태 배지 스타일. 목록(LIVE·INTERRUPTED)과 상세(4종)가 같이 쓴다(FE-D095 (1), FE-D101 (4)). */
export const STATUS_BADGE: Record<BroadcastStatus, string | undefined> = {
  READY: styles.badgeReady,
  LIVE: styles.badgeLive,
  INTERRUPTED: styles.badgeInterrupted,
  ENDED: styles.badgeEnded,
};
