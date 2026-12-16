import { useEffect, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isBroadcastNotFound } from '../broadcast/broadcastApi';
import { fetchChatConnectionCount } from './chatApi';

/** 접속자 수 조회 간격(FE-D171 (1)). 앞 요청이 끝난 뒤부터 센다. */
export const CONNECTION_COUNT_POLL_MS = 10_000;

/** hidden: 보이지 않음(ENDED·404). loading: 첫 응답 전(숫자 없음). unknown: 정상 조회 이력 없이 실패했거나 집계 불가다. */
export type ChatConnectionCountView = { kind: 'hidden' } | { kind: 'loading' } | { kind: 'count'; count: number } | { kind: 'unknown' };

/**
 * 채팅 접속자 수 조회(FE-D171·FE-D172). 채팅 연결의 상태를 보지 않고, 결과도 이 값에만 쓴다.
 *
 * - 바로 조회하고, 요청이 끝난 뒤 10초 뒤에 다음 조회를 예약한다. 요청은 한 번에 하나다.
 * - 탭이 숨으면 예약만 지운다. 진행 중인 요청은 끝까지 두고 값을 반영하되 다음 조회는 예약하지 않는다. 다시 보이면 바로 조회하고, 요청이
 *   진행 중이면 그 요청을 쓴다.
 * - null·실패면 마지막 정상 값을 유지하고 다음 주기에 조회한다. 시청자 수(FE-D135)는 바로 확인 불가로 바꾸는 점이 다르다.
 * - 방송 없음 404(`BROADCAST_NOT_FOUND`)면 이 방송에서는 더 조회하지 않는다. code 없는 404는 일반 실패다.
 * - ENDED가 되거나 방송이 바뀌거나 화면을 떠나면 요청을 취소하고 타이머·리스너를 정리한다.
 */
export function useChatConnectionCount(client: ApiClient, broadcastId: number, ended: boolean): ChatConnectionCountView {
  /** 마지막 정상 값(없으면 null)과 그 방송 ID. 방송이 바뀌면 이전 방송의 값을 쓰지 않는다. */
  const [latest, setLatest] = useState<{ broadcastId: number; count: number | null } | null>(null);
  const [notFoundId, setNotFoundId] = useState<number | null>(null);
  const stopped = ended || notFoundId === broadcastId;

  useEffect(() => {
    if (stopped) return undefined;
    const abort = new AbortController();
    let pending = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const hidden = () => document.visibilityState === 'hidden';

    const load = () => {
      timer = undefined;
      pending = true;
      const settle = (count: number | null) => {
        if (abort.signal.aborted) return;
        pending = false;
        setLatest((previous) => (count === null && previous?.broadcastId === broadcastId ? previous : { broadcastId, count }));
        if (!hidden()) timer = setTimeout(load, CONNECTION_COUNT_POLL_MS);
      };
      fetchChatConnectionCount(client, broadcastId, abort.signal).then(settle, (error: unknown) => {
        if (isBroadcastNotFound(error) && !abort.signal.aborted) setNotFoundId(broadcastId);
        else settle(null);
      });
    };

    const onVisibility = () => {
      if (hidden()) {
        clearTimeout(timer);
        timer = undefined;
      } else if (!pending && timer === undefined) load();
    };

    document.addEventListener('visibilitychange', onVisibility);
    onVisibility();
    return () => {
      abort.abort();
      clearTimeout(timer);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [client, broadcastId, stopped]);

  if (stopped) return { kind: 'hidden' };
  if (latest?.broadcastId !== broadcastId) return { kind: 'loading' };
  return latest.count === null ? { kind: 'unknown' } : { kind: 'count', count: latest.count };
}
