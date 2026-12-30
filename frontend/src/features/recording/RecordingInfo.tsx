import { BROADCAST_TIME_FORMAT } from '../broadcast';
import type { Recording } from './recordingApi';
import styles from './Recording.module.css';
import { formatDuration } from './recordingPaths';
import { RECORDING_TEXT } from './recordingText';

/** 방송자·방송 시작 시각·영상 길이·일부 녹화(FE-D248 (1)). 목록과 상세가 함께 쓴다. */
export function RecordingInfo({ recording }: { recording: Recording }) {
  return (
    <div className={styles.info}>
      <span className={styles.meta}>{recording.ownerNickname}</span>
      <span className={styles.meta}>
        {RECORDING_TEXT.startedAt} <time dateTime={recording.startedAt}>{BROADCAST_TIME_FORMAT.format(new Date(recording.startedAt))}</time> · {RECORDING_TEXT.duration}{' '}
        {formatDuration(recording.durationMs)}
      </span>
      {recording.partial && <span className={styles.partial}>{RECORDING_TEXT.partial}</span>}
    </div>
  );
}
