import { isCancelledError, useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { remainingUntil, waitUntil } from '../../shared/time/deadline';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import { isBroadcastNotFound, type BroadcastDetail, type BroadcastStatus } from './broadcastApi';
import { broadcastDetailQuery, fetchFreshDetail, isDetailNotFound, notFoundDetail, type DetailCache } from './broadcastQueries';

/** 상세 polling 간격(FE-D102 (1)). 앞 요청이 끝난 뒤부터 센다. */
export const DETAIL_POLL_MS = 5_000;

export type DetailView =
  | { kind: 'loading' }
  | { kind: 'notFound' }
  | { kind: 'error' }
  | { kind: 'loaded'; broadcast: BroadcastDetail; stale: boolean };

/** Hook이 가진 화면 조율 상태. 방송 데이터는 갖지 않고 Query 캐시에서 읽는다(RF-D023 (2)). */
type ViewState = { kind: 'loading' } | { kind: 'notFound' } | { kind: 'error' } | { kind: 'loaded'; stale: boolean };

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
 * - 화면을 떠나면 타이머를 지우고, 그 뒤 도착한 응답은 반영하지 않는다.
 *
 * Query 공유(RF-D023 (1)·(2), DQ1·DQ4·DQ5): 요청 실행·캐시·취소는 TanStack Query가 맡고, 위 조율 규칙은 이 Hook이 맡는다.
 * - 예약된 polling과 첫 조회는 `fetchQuery`로 한다. 같은 방송을 보는 다른 소비자(상세·스튜디오)의 진행 중 요청이 있으면 그 요청을 함께 쓴다.
 *   그 시점 뒤에 시작한 응답이 필요한 조회(탭 복귀·마감 확인·수동 새로고침·상태 확인)는 `fetchFreshDetail`로 진행 중 요청을 새 요청으로 바꾼다.
 * - 방송 데이터는 Query 캐시 하나에만 있다. 화면은 같은 key 구독(`enabled: false`, 자동 조회 없음)으로 읽는다.
 * - 이 화면이 직접 받은 첫 응답 전에는 캐시를 쓰지 않는다(이전 방문의 값은 정상 응답이나 판단 근거가 아니다).
 * - 그 뒤 다른 소비자가 받은 응답은 표시·상태 변경 안내에만 반영한다. 이 화면의 다음 조회 예약·실패 뒤 멈춤은 바꾸지 않는다.
 * - 화면을 떠나도 진행 중 요청을 직접 취소하지 않는다. 같은 key를 구독하는 소비자가 없어질 때 Query가 취소한다.
 * - 서버가 확정한 방송 부재(404, 삭제 알림)는 캐시에 부재 표시로 남겨 다른 소비자도 멈추게 한다. 요청 취소는 부재가 아니다.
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
  const queryClient = useQueryClient();
  const { data } = useQuery({ ...broadcastDetailQuery(client, id), enabled: false });
  const [state, setState] = useState<ViewState>({ kind: 'loading' });
  const [busy, setBusy] = useState(true);
  const [changedStatus, setChangedStatus] = useState<BroadcastStatus | null>(null);
  const [checking, setChecking] = useState(false);
  const refreshRef = useRef<() => void>(() => undefined);
  const checkRef = useRef<(keepOnFailure: boolean) => void>(() => undefined);
  const deletedRef = useRef<() => void>(() => undefined);
  const keepPollingRef = useRef(false);
  const onKeepPollingRef = useRef<() => void>(() => undefined);
  const onDataRef = useRef<(data: DetailCache | undefined) => void>(() => undefined);

  useEffect(() => {
    const options = broadcastDetailQuery(client, id);
    const key = options.queryKey;
    /** 들어올 때 캐시에 있던 값(이전 방문). 이 값은 이 화면의 응답·부재 판단에 쓰지 않는다. */
    const initialData = queryClient.getQueryData(key);
    let disposed = false;
    /** 이 화면의 진행 중 조회. 다른 소비자와 같은 요청을 함께 쓸 수 있어 취소 수단이 아니라 차례 표시다. */
    let inFlight: object | null = null;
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
      clearTimers();
      setChangedStatus(null);
      setState({ kind: 'notFound' });
    };
    /** 상태 확인을 더 하지 않는다(실패·404·ENDED). */
    const dropCheck = () => {
      checkPending = false;
      checkKeepsOnFailure = false;
      setChecking(false);
    };
    /** 서버가 확정한 부재를 다른 소비자에게도 알린다(DQ5). 진행 중인 같은 요청의 취소와 그에 따른 이전 상태 복원은 cancel 호출 안에서 끝난다. */
    const publishNotFound = (cancelShared: boolean) => {
      if (cancelShared) void queryClient.cancelQueries({ queryKey: key, exact: true });
      queryClient.setQueryData<DetailCache>(key, notFoundDetail());
    };

    /**
     * 조회를 시작한다. fresh면 이 시점 뒤에 시작한 요청의 응답이 필요하다(탭 복귀·마감 확인·수동 새로고침·상태 확인).
     * 이때 다른 소비자가 먼저 시작한 같은 요청이 진행 중이면 그 요청을 새 요청으로 바꾼다. 그 소비자도 새 요청의 결과(실패 포함)를 받는다.
     * 예약된 polling과 첫 조회는 진행 중인 요청을 함께 쓴다.
     */
    const startFetch = (fresh: boolean): Promise<DetailCache> =>
      fresh ? fetchFreshDetail(queryClient, client, id) : queryClient.fetchQuery(options);

    const load = (fresh = false) => {
      if (disposed || inFlight !== null) return;
      const cached = queryClient.getQueryData(key);
      // 다른 소비자가 부재를 확정했다(이전 방문의 표시는 아니다)
      if (cached !== initialData && isDetailNotFound(cached)) {
        stopAsNotFound();
        return;
      }
      clearTimers();
      checkPending = false;
      checkKeepsOnFailure = false;
      const deadline = uncheckedDeadline();
      if (deadline !== null && deadlinePassed(deadline)) checkedDeadline = deadline;
      const mine = {};
      inFlight = mine;
      setBusy(true);
      const finish = () => {
        inFlight = null;
        setBusy(false);
        if (!checkPending) setChecking(false);
      };
      /** 다른 소비자가 같은 요청을 취소했다. 응답도 실패도 아니므로 부재로 보지 않고 다음 차례를 이어 간다. */
      const interrupted = () => {
        if (stopped) return;
        if (current === null) load();
        else schedule();
      };
      startFetch(fresh).then(
        (result) => {
          if (disposed || inFlight !== mine) return;
          finish();
          // 취소로 복원된 이전 값은 이번 응답이 아니다(이전 방문 값·부재 표시 포함)
          if (result === cached) {
            interrupted();
            return;
          }
          if (isDetailNotFound(result)) {
            dropCheck();
            stopAsNotFound();
            return;
          }
          const broadcast = result;
          if (current !== null && current.status !== broadcast.status) setChangedStatus(broadcast.status);
          current = broadcast;
          failed = false;
          setState({ kind: 'loaded', stale: false });
          if (broadcast.status === 'ENDED') dropCheck();
          schedule();
        },
        (error: unknown) => {
          if (disposed || inFlight !== mine) return;
          finish();
          if (isCancelledError(error)) {
            interrupted();
            return;
          }
          refetchAfterLoad = false;
          if (isBroadcastNotFound(error)) {
            dropCheck();
            stopAsNotFound();
            publishNotFound(false);
            return;
          }
          // 숨은 동안 접수한 확인과 keepOnFailure 확인은 이 실패와 관계없이 1회 한다(FE-D128 (3)). 보일 때 접수한 시청 확인은 끝낸다(FE-D126 (3))
          if (!checkKeepsOnFailure) dropCheck();
          failed = true;
          setState(current === null ? { kind: 'error' } : { kind: 'loaded', stale: true });
          if (current !== null) schedule();
          if (checkPending && !hidden()) load(true);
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
        load(true);
        return;
      }
      pollTimer = setTimeout(() => load(), DETAIL_POLL_MS);
      if (deadline !== null) {
        // 예약 타이머는 탭이 보이고 실패가 아니며 요청이 없을 때만 있다(숨김·조회 시작 때 지운다). 그래서 마감 순간에는 바로 조회한다
        stopDeadlineWait = waitUntil(parseIsoInstant(deadline, 'reconnectDeadlineAt'), () => {
          stopDeadlineWait = null;
          load(true);
        });
      }
    };

    const onVisibility = () => {
      if (paused()) {
        clearTimers();
        refetchAfterLoad = false;
      } else if (inFlight !== null) {
        if (autoRefreshing()) refetchAfterLoad = true;
      } else if (checkPending || (current !== null && autoRefreshing())) {
        load(true);
      }
    };

    refreshRef.current = () => {
      if (stopped || inFlight !== null) return;
      failed = false;
      load(true);
    };

    checkRef.current = (keepOnFailure) => {
      if (stopped || current === null || current.status === 'ENDED') return;
      checkPending = true;
      checkKeepsOnFailure ||= hidden() || keepOnFailure;
      setChecking(true);
      if (!hidden()) load(true);
    };

    /** 부재가 확정됐다. 진행 중이던 이 화면의 차례와 예약된 확인도 함께 끝낸다. */
    const endAsNotFound = () => {
      inFlight = null;
      setBusy(false);
      refetchAfterLoad = false;
      checkPending = false;
      checkKeepsOnFailure = false;
      setChecking(false);
      stopAsNotFound();
    };

    deletedRef.current = () => {
      endAsNotFound();
      // 진행 중인 같은 요청은 즉시 취소한다(다른 소비자 몫 포함, DQ4). 그 늦은 응답이 화면을 되살리지 않는다
      publishNotFound(true);
    };

    onDataRef.current = (next) => {
      if (disposed || stopped || next === initialData) return;
      if (isDetailNotFound(next)) {
        // 다른 소비자가 부재를 확정했다
        endAsNotFound();
        return;
      }
      // 이 화면의 첫 응답 전이거나 이미 반영한 응답이다
      if (next === undefined || current === null || next === current) return;
      // 다른 소비자가 받은 응답: 표시·상태 변경 안내만 반영하고 이 화면의 예약·실패 뒤 멈춤은 그대로 둔다
      if (current.status !== next.status) setChangedStatus(next.status);
      current = next;
      setState({ kind: 'loaded', stale: failed });
      if (next.status === 'ENDED') {
        // 직접 받은 ENDED와 같이 기다리던 상태 확인도 끝낸다(끝난 방송을 다시 조회하지 않는다)
        dropCheck();
        clearTimers();
      }
    };

    onKeepPollingRef.current = () => {
      if (!autoRefreshing() || paused()) clearTimers();
      else if (inFlight === null && pollTimer === null && current !== null) schedule();
    };

    document.addEventListener('visibilitychange', onVisibility);
    load();
    return () => {
      disposed = true;
      clearTimers();
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [client, id, queryClient]);

  useEffect(() => onDataRef.current(data), [data]);

  useEffect(() => {
    keepPollingRef.current = keepPolling;
    onKeepPollingRef.current();
  }, [keepPolling]);

  const checkStatus = useCallback((options?: { keepOnFailure?: boolean }) => checkRef.current(options?.keepOnFailure === true), []);

  const confirmDeleted = useCallback(() => deletedRef.current(), []);

  const view: DetailView =
    state.kind !== 'loaded'
      ? state
      : isDetailNotFound(data)
        ? { kind: 'notFound' }
        : data === undefined
          ? { kind: 'loading' }
          : { kind: 'loaded', broadcast: data, stale: state.stale };
  return { view, busy, changedStatus, refresh: () => refreshRef.current(), checking, checkStatus, confirmDeleted };
}
