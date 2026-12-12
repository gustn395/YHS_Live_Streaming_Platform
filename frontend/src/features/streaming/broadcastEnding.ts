import type { ApiClient } from '../../shared/api/apiClient';
import { stopBroadcast } from './streamingApi';

/** 방송 종료 요청의 상태(FE-D132). ended는 서버가 종료를 확정한 응답이다. */
export type EndingState =
  | { kind: 'idle' }
  | { kind: 'ending' }
  /** mediaStopped=false는 송출 연결 차단을 확인하지 못했다는 뜻이다(ST-D036 (2)). */
  | { kind: 'ended'; mediaStopped: boolean }
  | { kind: 'failed'; error: unknown };

export interface BroadcastEnding {
  getState(): EndingState;
  subscribe(listener: () => void): () => void;
  /** 종료 API를 보낸다. 종료 중이거나 이미 끝났으면 무시한다. 실패해도 자동으로 다시 보내지 않는다(FE-D132 (4)). 던지지 않는다. */
  end(): Promise<void>;
}

/** 방송 종료 요청만 맡는다. 캡처·연결 정리와 방송 상태 확인은 이 상태를 보는 스튜디오가 한다. */
export function createBroadcastEnding({ client, broadcastId }: { client: ApiClient; broadcastId: number }): BroadcastEnding {
  let state: EndingState = { kind: 'idle' };
  const listeners = new Set<() => void>();
  const change = (next: EndingState) => {
    state = next;
    listeners.forEach((listener) => listener());
  };

  return {
    getState: () => state,
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    async end() {
      if (state.kind === 'ending' || state.kind === 'ended') return;
      change({ kind: 'ending' });
      try {
        const { mediaStopped } = await stopBroadcast(client, broadcastId);
        change({ kind: 'ended', mediaStopped });
      } catch (error) {
        change({ kind: 'failed', error });
      }
    },
  };
}
