import type { ApiClient } from '../../shared/api/apiClient';
import styles from './ChatPanel.module.css';
import { CHAT_TEXT } from './chatText';
import { useChatConnectionCount } from './useChatConnectionCount';

/**
 * 채팅 접속자 수(FE-D170). 조회 상태를 여기에만 두어 값이 바뀌어도 패널과 메시지 목록을 다시 그리지 않는다.
 * 10초마다 바뀔 수 있으므로 live region에 넣지 않는다.
 */
export function ChatConnectionCount({ client, broadcastId, ended }: { client: ApiClient; broadcastId: number; ended: boolean }) {
  const view = useChatConnectionCount(client, broadcastId, ended);
  if (view.kind === 'hidden' || view.kind === 'loading') return null;
  if (view.kind === 'unknown') return <p className={styles.connections}>{CHAT_TEXT.connectionsUnknown}</p>;
  return (
    <p className={styles.connections}>
      <span>{CHAT_TEXT.connections(view.count)}</span>
      <span className={styles.connectionsBasis}>{CHAT_TEXT.connectionsBasis}</span>
    </p>
  );
}
