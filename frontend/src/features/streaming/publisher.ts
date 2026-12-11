import type { ApiClient } from '../../shared/api/apiClient';
import { startPublish, type PublishConnection, type SessionCleanup } from './mediaConnection';
import { MediaError } from './mediaFetch';
import { prepareStream } from './streamingApi';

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

export interface Publisher {
  /** 송출 준비 → WHIP 연결(FE-D114). 이미 송출 중이면 무시한다. 던지지 않고 실패도 onChange로 알린다. */
  start(stream: MediaStream): Promise<void>;
  /** 연결을 닫는다. 캡처는 멈추지 않는다(FE-D112). */
  stop(): void;
  /** 같은 연결의 영상만 바꾼다(FE-D115). 연결이 없거나 실패하면 거부한다. */
  replaceVideoTrack(track: MediaStreamTrack): Promise<void>;
}

interface PublisherOptions {
  client: ApiClient;
  broadcastId: number;
  onChange: (state: PublishState) => void;
}

export function createPublisher({ client, broadcastId, onChange }: PublisherOptions): Publisher {
  let state: PublishState = { kind: 'idle' };
  let connection: PublishConnection | null = null;
  /** 지금 송출 시도. 중단하면 abort하고, 다른 시도의 늦은 응답·알림은 버린다. */
  let attempt = new AbortController();

  const change = (next: PublishState) => {
    state = next;
    onChange(next);
  };

  return {
    async start(stream) {
      if (isPublishing(state)) return;
      const mine = new AbortController();
      attempt = mine;
      change({ kind: 'preparing' });
      try {
        const { publishUrl, publishCredential } = await prepareStream(client, broadcastId, mine.signal);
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
            connection = null;
            change({ kind: 'failed', error: new MediaError(next.failure) });
          },
        });
      } catch (error) {
        if (!mine.signal.aborted) change({ kind: 'failed', error });
      }
    },
    stop() {
      if (!isPublishing(state)) return;
      const mine = attempt;
      mine.abort();
      const closing = connection;
      connection = null;
      change({ kind: 'stopped', cleanup: null });
      void closing?.close().then((cleanup) => {
        if (attempt === mine) change({ kind: 'stopped', cleanup });
      });
    },
    async replaceVideoTrack(track) {
      if (connection === null) throw new Error('송출 연결 없음');
      await connection.replaceVideoTrack(track);
    },
  };
}
