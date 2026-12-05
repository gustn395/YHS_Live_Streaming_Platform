import { useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { remainingUntil, waitUntil } from '../../shared/time/deadline';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import { fetchBroadcastDetail, isBroadcastNotFound, type BroadcastDetail } from './broadcastApi';

/** 상세 polling 간격(FE-D102 (1)). 앞 요청이 끝난 뒤부터 센다. */
export const DETAIL_POLL_MS = 5_000;

export type DetailView =
  | { kind: 'loading' }
  | { kind: 'notFound' }
  | { kind: 'error' }
  | { kind: 'loaded'; broadcast: BroadcastDetail; stale: boolean };

/**
 * 방송 상세 조회와 상태 갱신(FE-D102~FE-D104). id가 바뀌면 화면이 key로 새로 마운트해 쓴다.
 *
 * - 요청은 한 번에 하나다. 성공하면 READY·LIVE·INTERRUPTED일 때 5초 뒤 다음 조회를 예약하고, ENDED·404면 멈춘다.
 * - 탭이 숨으면 예약을 지우고, 다시 보이면 즉시 조회한다. 실패한 뒤에는 시간·탭 복귀·마감으로 자동 조회하지 않고 수동 새로고침만 받는다(FE-D007).
 * - 마감 확인: INTERRUPTED의 마감이 지난 뒤 시작한 요청이 그 마감의 확인이다. 마감 순간 요청이 없고 탭이 보이면 바로 조회하고,
 *   요청이 진행 중이면 그 응답을 기다린 뒤 여전히 같은 마감의 INTERRUPTED이면 그때 1회 조회한다. 탭 복귀 조회가 마감 뒤라면 그 요청이 확인을 겸한다.
 * - 화면을 떠나면 요청을 abort하고 타이머를 지우며, 그 뒤 도착한 응답은 반영하지 않는다.
 */
export function useBroadcastDetail(client: ApiClient, id: number): { view: DetailView; busy: boolean; refresh: () => void } {
  const [view, setView] = useState<DetailView>({ kind: 'loading' });
  const [busy, setBusy] = useState(true);
  const refreshRef = useRef<() => void>(() => undefined);

  useEffect(() => {
    let disposed = false;
    let controller: AbortController | null = null;
    let pollTimer: ReturnType<typeof setTimeout> | null = null;
    let stopDeadlineWait: (() => void) | null = null;
    let current: BroadcastDetail | null = null;
    let failed = false;
    let stopped = false;
    /** 확인 요청을 이미 보낸 마감(같은 마감에 1회만). */
    let checkedDeadline: string | null = null;

    const hidden = () => document.visibilityState === 'hidden';
    const uncheckedDeadline = () =>
      current?.status === 'INTERRUPTED' && current.reconnectDeadlineAt !== checkedDeadline ? current.reconnectDeadlineAt : null;
    const deadlinePassed = (deadline: string) => remainingUntil(parseIsoInstant(deadline, 'reconnectDeadlineAt')) <= 0;
    const clearTimers = () => {
      if (pollTimer !== null) clearTimeout(pollTimer);
      pollTimer = null;
      stopDeadlineWait?.();
      stopDeadlineWait = null;
    };

    const load = () => {
      if (disposed || controller !== null) return;
      clearTimers();
      const deadline = uncheckedDeadline();
      if (deadline !== null && deadlinePassed(deadline)) checkedDeadline = deadline;
      const mine = new AbortController();
      controller = mine;
      setBusy(true);
      const finish = () => {
        controller = null;
        setBusy(false);
      };
      fetchBroadcastDetail(client, id, mine.signal).then(
        (broadcast) => {
          if (mine.signal.aborted) return;
          finish();
          current = broadcast;
          failed = false;
          setView({ kind: 'loaded', broadcast, stale: false });
          schedule();
        },
        (error: unknown) => {
          if (mine.signal.aborted) return;
          finish();
          if (isBroadcastNotFound(error)) {
            current = null;
            stopped = true;
            setView({ kind: 'notFound' });
            return;
          }
          failed = true;
          setView(current === null ? { kind: 'error' } : { kind: 'loaded', broadcast: current, stale: true });
        },
      );
    };

    const schedule = () => {
      if (stopped || failed || current?.status === 'ENDED' || hidden()) return;
      const deadline = uncheckedDeadline();
      if (deadline !== null && deadlinePassed(deadline)) {
        load();
        return;
      }
      pollTimer = setTimeout(load, DETAIL_POLL_MS);
      if (deadline !== null) {
        // 예약 타이머는 탭이 보이고 실패가 아니며 요청이 없을 때만 있다(숨김·조회 시작 때 지운다). 그래서 마감 순간에는 바로 조회한다
        stopDeadlineWait = waitUntil(parseIsoInstant(deadline, 'reconnectDeadlineAt'), () => {
          stopDeadlineWait = null;
          load();
        });
      }
    };

    const onVisibility = () => {
      if (hidden()) clearTimers();
      else if (!stopped && !failed && current !== null && current.status !== 'ENDED') load();
    };

    refreshRef.current = () => {
      if (stopped || controller !== null) return;
      failed = false;
      load();
    };

    document.addEventListener('visibilitychange', onVisibility);
    load();
    return () => {
      disposed = true;
      controller?.abort();
      clearTimers();
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [client, id]);

  return { view, busy, refresh: () => refreshRef.current() };
}
