import type { ApiClient } from '../../shared/api/apiClient';
import type { BroadcastStatus } from '../broadcast/broadcastApi';
import { useViewerCount } from './useViewerCount';
import styles from './WatchPlayer.module.css';
import { VIEWER_TEXT } from './watchText';

/**
 * 공개 방송 상세의 시청자 수(FE-D133~FE-D136). 첫 응답 전·READY·ENDED·404에는 아무것도 그리지 않는다.
 * 값이 5초마다 바뀌므로 live region(role="status"·aria-live)에 넣지 않는다.
 */
export function ViewerCount({ client, broadcastId, status }: { client: ApiClient; broadcastId: number; status: BroadcastStatus }) {
  const view = useViewerCount(client, broadcastId, status);
  if (view.kind === 'hidden' || view.kind === 'loading') return null;
  if (view.kind === 'unknown') return <p className={styles.viewers}>{VIEWER_TEXT.unknown}</p>;
  return (
    <p className={styles.viewers}>
      <span>{VIEWER_TEXT.count(view.count)}</span>
      <span className={styles.viewersBasis}>{VIEWER_TEXT.basis}</span>
    </p>
  );
}
