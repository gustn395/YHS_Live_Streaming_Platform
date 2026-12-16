import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { remainingUntil, waitUntil } from '../../shared/time/deadline';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import { fetchBroadcastDetail, isBroadcastNotFound, type BroadcastDetail, type BroadcastStatus } from './broadcastApi';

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
 * - 요청 중 탭 복귀(첫 조회 포함): 탭이 다시 보이기 전에 시작한 응답으로 복귀 조회를 대신하지 않는다. 그 응답 뒤 1회 조회하며, 마감 확인과 겹치면 한 요청으로 합친다.
 *   실패·404·ENDED·다시 숨김·화면 이탈이면 하지 않는다.
 * - keepPolling: 켜져 있는 동안 탭이 숨거나 조회가 실패해도 5초 간격 조회를 계속한다(FE-D118, 스튜디오 전용). ENDED·404면 똑같이 멈춘다.
 * - changedStatus: 이전 응답과 상태가 달라진 성공 응답의 새 상태(첫 조회·같은 상태는 그대로 둠, 404면 지움). 화면이 상주 status 영역에 안내한다.
 * - checkStatus: 시청 연결이 실패했을 때(FE-D126), 방송 종료 요청이 실패했을 때(FE-D132, keepOnFailure), 채팅이 상태 알림·권한 거부를 받았을 때(FE-D162, keepOnFailure) 방송 상태를 1회 새로 조회한다. 실패한 조회의 재시도가 아니라서 앞선 조회가 실패해 멈춘 상태에서도 하고,
 *   성공하면 자동 조회를 재개한다. 조회 중이면 그 응답 뒤에, 탭이 숨어 있으면 다시 보일 때 한다. 탭이 보일 때 접수했는데 기다리던 조회가 실패하면 확인도 끝낸다.
 *   숨은 동안 접수한 확인과 keepOnFailure 확인은 기다리던 조회(확인 접수 전에 시작한 것)가 실패해도 1회 한다(탭이 숨어 있으면 보일 때).
 *   checking은 확인을 기다리거나 하는 중인지다.
 * - confirmDeleted: 방송 삭제 알림(FE-D163 (3))을 404와 같은 최종 결과로 확정한다. 진행 중인 요청은 취소하고 그 뒤로는 조회하지 않아, 늦은
 *   응답이 화면을 되살리지 않는다.
 * - 화면을 떠나면 요청을 abort하고 타이머를 지우며, 그 뒤 도착한 응답은 반영하지 않는다.
 */
export function useBroadcastDetail(
  client: ApiClient,
  id: number,
  { keepPolling = false }: { keepPolling?: boolean } = {},
): {
  view: DetailView;
  busy: boolean;
  changedStatus: BroadcastStatus | null;
  refresh: () => void;
  checking: boolean;
  checkStatus: (options?: { keepOnFailure?: boolean }) => void;
  confirmDeleted: () => void;
} {
  const [view, setView] = useState<DetailView>({ kind: 'loading' });
  const [busy, setBusy] = useState(true);
  const [changedStatus, setChangedStatus] = useState<BroadcastStatus | null>(null);
  const [checking, setChecking] = useState(false);
  const refreshRef = useRef<() => void>(() => undefined);
  const checkRef = useRef<(keepOnFailure: boolean) => void>(() => undefined);
  const deletedRef = useRef<() => void>(() => undefined);
  const keepPollingRef = useRef(false);
  const onKeepPollingRef = useRef<() => void>(() => undefined);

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
    /** 요청 중에 탭이 다시 보였다: 그 응답 뒤 1회 조회한다. */
    let refetchAfterLoad = false;
    /** 방송 상태 확인을 요청받았고 아직 그 조회를 시작하지 않았다. */
    let checkPending = false;
    /** 기다리는 확인 중 하나라도 탭이 숨은 동안 접수했거나(FE-D128 (3)) keepOnFailure로 접수했다: 기다리던 조회가 실패해도 확인을 끝내지 않는다. 확인 조회를 시작하거나 확인을 끝내면 지운다. */
    let checkKeepsOnFailure = false;

    const hidden = () => document.visibilityState === 'hidden';
    /** 탭 숨김으로 조회를 멈췄는가. */
    const paused = () => hidden() && !keepPollingRef.current;
    /** 자동 조회(polling·마감 확인·탭 복귀)를 계속하는 상태인가. 실패·404·ENDED면 아니다(FE-D007, FE-D102. 실패의 예외는 FE-D118). */
    const autoRefreshing = () => !stopped && (!failed || keepPollingRef.current) && current?.status !== 'ENDED';
    const uncheckedDeadline = () =>
      current?.status === 'INTERRUPTED' && current.reconnectDeadlineAt !== checkedDeadline ? current.reconnectDeadlineAt : null;
    const deadlinePassed = (deadline: string) => remainingUntil(parseIsoInstant(deadline, 'reconnectDeadlineAt')) <= 0;
    const clearTimers = () => {
      if (pollTimer !== null) clearTimeout(pollTimer);
      pollTimer = null;
      stopDeadlineWait?.();
      stopDeadlineWait = null;
    };

    /** 없는 방송으로 확정한다. 자동·수동 조회를 모두 멈춘다. */
    const stopAsNotFound = () => {
      current = null;
      stopped = true;
      setChangedStatus(null);
      setView({ kind: 'notFound' });
    };

    const load = () => {
      if (disposed || controller !== null) return;
      clearTimers();
      checkPending = false;
      checkKeepsOnFailure = false;
      const deadline = uncheckedDeadline();
      if (deadline !== null && deadlinePassed(deadline)) checkedDeadline = deadline;
      const mine = new AbortController();
      controller = mine;
      setBusy(true);
      const finish = () => {
        controller = null;
        setBusy(false);
        if (!checkPending) setChecking(false);
      };
      /** 확인을 더 하지 않는다(실패·404·ENDED). */
      const dropCheck = () => {
        checkPending = false;
        checkKeepsOnFailure = false;
        setChecking(false);
      };
      fetchBroadcastDetail(client, id, mine.signal).then(
        (broadcast) => {
          if (mine.signal.aborted) return;
          finish();
          if (current !== null && current.status !== broadcast.status) setChangedStatus(broadcast.status);
          current = broadcast;
          failed = false;
          setView({ kind: 'loaded', broadcast, stale: false });
          if (broadcast.status === 'ENDED') dropCheck();
          schedule();
        },
        (error: unknown) => {
          if (mine.signal.aborted) return;
          finish();
          refetchAfterLoad = false;
          if (isBroadcastNotFound(error)) {
            dropCheck();
            stopAsNotFound();
            return;
          }
          // 숨은 동안 접수한 확인과 keepOnFailure 확인은 이 실패와 관계없이 1회 한다(FE-D128 (3)). 보일 때 접수한 시청 확인은 끝낸다(FE-D126 (3))
          if (!checkKeepsOnFailure) dropCheck();
          failed = true;
          setView(current === null ? { kind: 'error' } : { kind: 'loaded', broadcast: current, stale: true });
          if (current !== null) schedule();
          if (checkPending && !hidden()) load();
        },
      );
    };

    const schedule = () => {
      const refetch = refetchAfterLoad || checkPending;
      refetchAfterLoad = false;
      if (!autoRefreshing() || paused()) return;
      const deadline = uncheckedDeadline();
      // 마감 확인과 요청 중 탭 복귀를 한 요청으로 합친다(마감 뒤 시작하므로 확인도 겸한다)
      if (refetch || (deadline !== null && deadlinePassed(deadline))) {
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
      if (paused()) {
        clearTimers();
        refetchAfterLoad = false;
      } else if (controller !== null) {
        if (autoRefreshing()) refetchAfterLoad = true;
      } else if (checkPending || (current !== null && autoRefreshing())) {
        load();
      }
    };

    refreshRef.current = () => {
      if (stopped || controller !== null) return;
      failed = false;
      load();
    };

    checkRef.current = (keepOnFailure) => {
      if (stopped || current === null || current.status === 'ENDED') return;
      checkPending = true;
      checkKeepsOnFailure ||= hidden() || keepOnFailure;
      setChecking(true);
      if (!hidden()) load();
    };

    deletedRef.current = () => {
      controller?.abort();
      controller = null;
      clearTimers();
      refetchAfterLoad = false;
      checkPending = false;
      setBusy(false);
      setChecking(false);
      stopAsNotFound();
    };

    onKeepPollingRef.current = () => {
      if (!autoRefreshing() || paused()) clearTimers();
      else if (controller === null && pollTimer === null && current !== null) schedule();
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

  useEffect(() => {
    keepPollingRef.current = keepPolling;
    onKeepPollingRef.current();
  }, [keepPolling]);

  const checkStatus = useCallback((options?: { keepOnFailure?: boolean }) => checkRef.current(options?.keepOnFailure === true), []);

  const confirmDeleted = useCallback(() => deletedRef.current(), []);

  return { view, busy, changedStatus, refresh: () => refreshRef.current(), checking, checkStatus, confirmDeleted };
}
