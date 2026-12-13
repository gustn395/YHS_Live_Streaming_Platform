import { useEffect, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isBroadcastNotFound, type BroadcastStatus } from '../broadcast/broadcastApi';
import { fetchViewerCount } from './streamingApi';

/** 시청자 수 조회 간격(FE-D134 (1)). 앞 요청이 끝난 뒤부터 센다. 서버 캐시(ST-D046 5초)와 같다. */
export const VIEWER_POLL_MS = 5_000;

/** hidden: 보이지 않음(READY·ENDED·404). loading: 첫 응답 전(숫자 없음, FE-D136 (2)). unknown: 집계 불가·조회 실패(FE-D135 (1)). */
export type ViewerCountView = { kind: 'hidden' } | { kind: 'loading' } | { kind: 'count'; count: number } | { kind: 'unknown' };

/**
 * 공개 방송 상세의 시청자 수 조회(FE-D134·FE-D135). 상세 상태 갱신과는 따로 돈다.
 *
 * - LIVE·INTERRUPTED가 되면 바로 조회하고, 응답이 끝난 뒤 5초 뒤에 다음 조회를 예약한다. 요청은 한 번에 하나다.
 *   조회 여부만 의존성으로 두어 LIVE↔INTERRUPTED 전이로는 다시 시작하지 않는다. READY·ENDED면 요청을 취소하고 숨긴다.
 * - 탭이 숨으면 진행 중 요청을 취소하고 예약을 지운다(늦은 응답은 반영하지 않음). 다시 보이면 바로 1회 조회한다.
 * - null·실패는 unknown으로 두고 다음 주기에 조회한다(자동 Retry가 아니다, FE-D007). 404(`BROADCAST_NOT_FOUND`)는 숨기고 이 방송에서는 더 조회하지 않는다. 코드 없는 404는 일반 실패로 본다.
 * - 방송이 바뀌거나 화면을 떠나면 요청을 취소하고 타이머·리스너를 정리한다.
 */
export function useViewerCount(client: ApiClient, broadcastId: number, status: BroadcastStatus): ViewerCountView {
  const watching = status === 'LIVE' || status === 'INTERRUPTED';
  /** 마지막 응답의 표시와 그 방송 ID. 방송이 바뀌면 이전 방송의 값을 보이지 않는다. */
  const [latest, setLatest] = useState<{ broadcastId: number; view: ViewerCountView } | null>(null);
  /** 404를 받은 방송 ID. 전이·탭 복귀로도 다시 조회하지 않는다(FE-D135 (3)). */
  const [notFoundId, setNotFoundId] = useState<number | null>(null);

  useEffect(() => {
    if (!watching || notFoundId === broadcastId) return;
    let disposed = false;
    let controller: AbortController | null = null;
    let timer: ReturnType<typeof setTimeout> | null = null;

    const hidden = () => document.visibilityState === 'hidden';
    const stop = () => {
      controller?.abort();
      controller = null;
      if (timer !== null) clearTimeout(timer);
      timer = null;
    };

    const load = () => {
      if (disposed || controller !== null || hidden()) return;
      if (timer !== null) clearTimeout(timer);
      timer = null;
      const mine = new AbortController();
      controller = mine;
      const done = () => {
        controller = null;
        if (!hidden()) timer = setTimeout(load, VIEWER_POLL_MS);
      };
      fetchViewerCount(client, broadcastId, mine.signal).then(
        ({ viewerCount }) => {
          if (mine.signal.aborted) return;
          setLatest({ broadcastId, view: viewerCount === null ? { kind: 'unknown' } : { kind: 'count', count: viewerCount } });
          done();
        },
        (error: unknown) => {
          if (mine.signal.aborted) return;
          if (isBroadcastNotFound(error)) {
            controller = null;
            setNotFoundId(broadcastId);
            return;
          }
          setLatest({ broadcastId, view: { kind: 'unknown' } });
          done();
        },
      );
    };

    const onVisibility = () => {
      if (hidden()) stop();
      else load();
    };

    document.addEventListener('visibilitychange', onVisibility);
    load();
    return () => {
      disposed = true;
      stop();
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [client, broadcastId, watching, notFoundId]);

  if (!watching || notFoundId === broadcastId) return { kind: 'hidden' };
  return latest?.broadcastId === broadcastId ? latest.view : { kind: 'loading' };
}
