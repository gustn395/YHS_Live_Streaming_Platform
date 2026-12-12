import type { ApiClient } from '../../shared/api/apiClient';
import type { BroadcastStatus } from '../broadcast/broadcastApi';
import { startPlayback, type PlaybackConnection } from './mediaConnection';
import { fetchStreamPlayback } from './streamingApi';

/** 이 화면의 시청 연결 상태. 방송 상태(LIVE·ENDED 등)가 아니다(FE-D127). */
export type PlaybackState =
  /** 자동 연결 전(처음 LIVE, INTERRUPTED→LIVE 전이). */
  | { kind: 'waiting' }
  | { kind: 'connecting' }
  | { kind: 'connected'; stream: MediaStream }
  /** 끊겼지만 저절로 복구될 수 있다. */
  | { kind: 'unstable'; stream: MediaStream }
  | { kind: 'failed' }
  /** 방송이 LIVE를 벗어나 닫았다. INTERRUPTED→LIVE 전이에서만 자동으로 다시 연결한다(FE-D131). */
  | { kind: 'manual' };

export interface PlaybackSession {
  /**
   * 서버가 준 방송 상태를 알린다. LIVE면 처음 한 번 자동 연결하고(FE-D125), INTERRUPTED·ENDED면 닫는다(FE-D127).
   * INTERRUPTED에서 LIVE로 바뀔 때마다 한 번 자동으로 다시 연결한다(FE-D131).
   */
  update(status: BroadcastStatus): void;
  /** 수동 연결(FE-D126 (4)). 방송이 LIVE이고 연결 중이거나 연결돼 있지 않을 때만 한다. */
  connect(): void;
  /** 화면을 떠난다. 연결을 닫고 더 알리지 않는다. */
  dispose(): void;
}

interface PlaybackSessionOptions {
  client: ApiClient;
  broadcastId: number;
  onChange: (state: PlaybackState) => void;
}

export function createPlaybackSession({ client, broadcastId, onChange }: PlaybackSessionOptions): PlaybackSession {
  let state: PlaybackState = { kind: 'waiting' };
  let status: BroadcastStatus | null = null;
  let disposed = false;
  let connection: PlaybackConnection | null = null;
  /** 지금 연결 시도. 닫으면 abort하고, 그 시도의 늦은 응답·알림은 버린다. */
  let attempt = new AbortController();

  const change = (next: PlaybackState) => {
    state = next;
    onChange(next);
  };

  const disconnect = () => {
    attempt.abort();
    // POST 중이면 mediaConnection이 응답을 기다려 서버 세션을 지운다(FE-D112 (4))
    void connection?.close();
    connection = null;
  };

  const start = async () => {
    disconnect();
    const mine = new AbortController();
    attempt = mine;
    change({ kind: 'connecting' });
    try {
      const playback = await fetchStreamPlayback(client, broadcastId, mine.signal);
      if (mine.signal.aborted) return;
      if (playback.status !== 'LIVE' || playback.playbackUrl === null) {
        change({ kind: 'failed' });
        return;
      }
      const opened = startPlayback({
        playbackUrl: playback.playbackUrl,
        onStateChange: ({ kind }) => {
          if (mine.signal.aborted) return;
          switch (kind) {
            case 'connected':
              change({ kind: 'connected', stream: opened.stream });
              break;
            case 'disconnected':
              change({ kind: 'unstable', stream: opened.stream });
              break;
            case 'failed':
              change({ kind: 'failed' });
              break;
          }
        },
      });
      connection = opened;
    } catch {
      if (!mine.signal.aborted) change({ kind: 'failed' });
    }
  };

  /** 숨은 탭에서는 시작하지 않고 탭이 보일 때 한다(FE-D128). */
  const autoConnect = () => {
    if (!disposed && status === 'LIVE' && state.kind === 'waiting' && document.visibilityState === 'visible') void start();
  };
  document.addEventListener('visibilitychange', autoConnect);

  return {
    update(next) {
      if (disposed) return;
      const previous = status;
      status = next;
      if (next === 'INTERRUPTED' || next === 'ENDED') {
        if (state.kind === 'manual') return;
        disconnect();
        change({ kind: 'manual' });
        return;
      }
      // 송출이 재개됐다: 전이마다 한 번 자동 연결 대기로 돌린다. 숨은 탭이면 보일 때 연결한다(FE-D128)
      if (previous === 'INTERRUPTED' && next === 'LIVE' && state.kind === 'manual') change({ kind: 'waiting' });
      autoConnect();
    },
    connect() {
      if (disposed || status !== 'LIVE') return;
      if (state.kind === 'failed' || state.kind === 'manual') void start();
    },
    dispose() {
      disposed = true;
      document.removeEventListener('visibilitychange', autoConnect);
      disconnect();
    },
  };
}
