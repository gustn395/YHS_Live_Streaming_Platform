import type { ApiClient } from '../../shared/api/apiClient';
import { startPublish, type PublishConnection, type SessionCleanup } from './mediaConnection';
import { MediaError } from './mediaFetch';
import { prepareStream, reconnectStream, type PreparedStream } from './streamingApi';

/** 이 화면의 송출 연결 상태. 방송 상태(LIVE·ENDED 등)가 아니다(FE-D117 (2)). */
export type PublishState =
  | { kind: 'idle' }
  /** 송출 준비(/start) 요청 중. */
  | { kind: 'preparing' }
  | { kind: 'connecting' }
  | { kind: 'connected' }
  /** 끊겼지만 저절로 복구될 수 있다. */
  | { kind: 'disconnected' }
  /** error는 ApiError 또는 MediaError다. */
  | { kind: 'failed'; error: unknown }
  /** 사용자가 중단했다. cleanup은 서버 세션 정리 결과이고 아직 모르면 null이다. */
  | { kind: 'stopped'; cleanup: SessionCleanup | null };

/** 시작을 눌러 아직 끝나지 않은 상태인가. 중복 시작과 화면 이탈을 이것으로 막는다. */
export function isPublishing({ kind }: PublishState): boolean {
  return kind === 'preparing' || kind === 'connecting' || kind === 'connected' || kind === 'disconnected';
}

/** 재연결을 보낼 수 있는 연결 상태인가: 송출 중이 아니거나, 끊긴 채 남은 연결(disconnected)이라 교체할 수 있다(FE-D130 (3)). 서버 상태·마감은 따로 본다. */
export function canReplaceByReconnect(state: PublishState): boolean {
  return !isPublishing(state) || state.kind === 'disconnected';
}

export interface Publisher {
  /** 송출 준비 → WHIP 연결(FE-D114). 이미 송출 중이면 무시한다. 던지지 않고 실패도 onChange로 알린다. */
  start(stream: MediaStream): Promise<void>;
  /**
   * 재연결 API → 새 WHIP 연결(FE-D130). 송출 중이면 무시하되, 끊긴 채 남은 연결(disconnected)은 교체한다. 남은 이전 연결을 먼저 닫고, 이전 자격증명·연결·Location을 다시 쓰지 않는다.
   * 방송 상태(INTERRUPTED·마감)는 부르는 쪽이 확인한다.
   */
  reconnect(stream: MediaStream): Promise<void>;
  /** 연결을 닫는다. 캡처는 멈추지 않는다(FE-D112). */
  stop(): void;
  /** 재연결로 연결을 맺는 중이면 그 시도만 취소하고 idle로 돌아간다(FE-D132 (5)). 정상 송출과 처음 시작한 송출은 건드리지 않는다. */
  cancelReconnect(): void;
  /** 같은 연결의 영상만 바꾼다(FE-D115). 연결이 없거나 실패하면 거부한다. */
  replaceVideoTrack(track: MediaStreamTrack): Promise<void>;
}

type Prepare = (client: ApiClient, broadcastId: number, signal: AbortSignal) => Promise<PreparedStream>;

interface PublisherOptions {
  client: ApiClient;
  broadcastId: number;
  onChange: (state: PublishState) => void;
  /** 지금 연결이 실제로 보내는 영상 코덱(FE-D244). 연결이 없거나 아직 모르면 null이다. */
  onVideoCodec: (mimeType: string | null) => void;
}

export function createPublisher({ client, broadcastId, onChange, onVideoCodec }: PublisherOptions): Publisher {
  let state: PublishState = { kind: 'idle' };
  let connection: PublishConnection | null = null;
  /** 지금 송출 시도. 중단하면 abort하고, 다른 시도의 늦은 응답·알림은 버린다. */
  let attempt = new AbortController();
  /** 지금 시도가 재연결인가. */
  let reconnecting = false;

  const change = (next: PublishState) => {
    state = next;
    onChange(next);
  };

  /** 연결이 없으면 송출 코덱도 모름이다(FE-D244). 닫는 것은 부르는 쪽이 한다. */
  const clearConnection = () => {
    connection = null;
    onVideoCodec(null);
  };

  const open = async (stream: MediaStream, prepare: Prepare, isReconnect: boolean) => {
    // 끊긴 채 남은 연결(disconnected)은 재연결만 교체할 수 있다. 서버 INTERRUPTED·마감 확인은 부르는 쪽이 한다(FE-D130)
    if (isReconnect ? !canReplaceByReconnect(state) : isPublishing(state)) return;
    // 이전 시도(실패·중단)의 늦은 알림이 새 연결 상태를 바꾸지 않게 한다
    attempt.abort();
    const mine = new AbortController();
    attempt = mine;
    reconnecting = isReconnect;
    // 중단한 연결의 정리는 stop()이 이미 맡았다. 남은 것이 있으면 새 연결 전에 닫는다(POST 중이면 응답을 기다려 DELETE한다, FE-D112 (4)).
    void connection?.close();
    clearConnection();
    change({ kind: 'preparing' });
    try {
      const { publishUrl, publishCredential } = await prepare(client, broadcastId, mine.signal);
      if (mine.signal.aborted) return;
      change({ kind: 'connecting' });
      connection = startPublish({
        publishUrl,
        credential: publishCredential,
        stream,
        onStateChange: (next) => {
          if (mine.signal.aborted || next.kind === 'closed') return;
          if (next.kind !== 'failed') {
            change(next);
            return;
          }
          clearConnection();
          change({ kind: 'failed', error: new MediaError(next.failure) });
        },
        onVideoCodec: (mimeType) => {
          if (!mine.signal.aborted) onVideoCodec(mimeType);
        },
      });
    } catch (error) {
      if (!mine.signal.aborted) change({ kind: 'failed', error });
    }
  };

  return {
    start: (stream) => open(stream, prepareStream, false),
    reconnect: (stream) => open(stream, reconnectStream, true),
    stop() {
      if (!isPublishing(state)) return;
      const mine = attempt;
      mine.abort();
      const closing = connection;
      clearConnection();
      change({ kind: 'stopped', cleanup: null });
      void closing?.close().then((cleanup) => {
        if (attempt === mine) change({ kind: 'stopped', cleanup });
      });
    },
    cancelReconnect() {
      if (!reconnecting || (state.kind !== 'preparing' && state.kind !== 'connecting')) return;
      attempt.abort();
      void connection?.close();
      clearConnection();
      change({ kind: 'idle' });
    },
    async replaceVideoTrack(track) {
      if (connection === null) throw new Error('송출 연결 없음');
      await connection.replaceVideoTrack(track);
    },
  };
}
