import { Link } from 'react-router';
import type { Recording } from './recordingApi';
import styles from './Recording.module.css';
import { RecordingInfo } from './RecordingInfo';
import type { ListReturnState } from './recordingPaths';

/** 다시보기 목록 항목(FE-D248 (1)). 상세의 `목록으로`가 보던 페이지로 돌아오도록 returnState를 넘긴다. */
export function ReplayList({ items, busy, returnState }: { items: Recording[]; busy: boolean; returnState: ListReturnState }) {
  return (
    <ul className={styles.list} aria-busy={busy || undefined}>
      {items.map((recording) => (
        <li key={recording.id} className={styles.item}>
          <strong className={styles.title}>
            <Link to={`/recordings/${recording.id}`} state={returnState}>
              {recording.title}
            </Link>
          </strong>
          <RecordingInfo recording={recording} />
        </li>
      ))}
    </ul>
  );
}
