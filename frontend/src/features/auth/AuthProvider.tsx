import { useCallback, useEffect, useLayoutEffect, useMemo, useReducer, useRef, useState, type ReactNode } from 'react';
import type { ApiClient, AuthBridge, AuthLockedSend } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import type { AuthAdapter } from './authAdapter';
import type { AuthMessage } from './authChannel';
import { AuthContext, type AuthContextValue, type LogoutResult } from './authContext';
import { authReducer, initialAuthState, type AuthState, type ReportedSessionEnd, type ServerSignOutReason, type SessionEndReason } from './authState';
import { classifyInitFailure } from './classifyInitFailure';
import type { AuthPrincipal } from './memberAuthApi';
import type { CheckResult } from './refreshCoordinator';
import { createSessionScope } from './sessionScope';

/**
 * 인증 초기화 전체 상한. HTTP Timeout(10초)과 별개로 무한 로딩을 막는다. FE-05에서 공통 잠금 대기(30초)와
 * 보유(25초)를 포함하도록 15초에서 60초로 늘렸다(FE-D046 (4)).
 */
export const AUTH_INIT_DEADLINE_MS = 60_000;
/** 탭 재활성화 확인의 최소 간격(FE-D051 (2)). BFCache 복원과 다른 탭 알림은 이 간격과 관계없이 확인한다. */
export const VISIBILITY_RECHECK_MS = 60_000;

interface AuthProviderProps<P> {
  adapter: AuthAdapter<P>;
  client: ApiClient;
  deadlineMs?: number;
  /** 세션 상실을 한 번만 알린다(동시 401 중복 방지). */
  onSessionLost?: () => void;
  children: ReactNode;
}

interface ActiveInit {
  id: number;
  controller: AbortController;
  timer: ReturnType<typeof setTimeout>;
}

const asPrincipal = (value: unknown): AuthPrincipal | null =>
  typeof value === 'object' && value !== null && typeof (value as AuthPrincipal).memberId === 'number' ? (value as AuthPrincipal) : null;

/**
 * 인증 상태(Context + useReducer, FE-D009)와 API Client 브리지를 연결한다.
 * Reducer는 순수하고, 취소·타이머·네트워크 같은 부수 효과는 여기서만 다룬다.
 * 어댑터가 인증 생명주기(lifecycle, FE-D045~FE-D052)를 주면 자동 복구·탭 동기화·재활성화 확인·로그아웃을 연결한다.
 */
export function AuthProvider<P>({
  adapter,
  client,
  deadlineMs = AUTH_INIT_DEADLINE_MS,
  onSessionLost,
  children,
}: AuthProviderProps<P>) {
  const [state, dispatch] = useReducer(authReducer<P>, initialAuthState as AuthState<P>);
  // 비동기 콜백(복구·알림·재확인)이 최신 principal을 읽는다. 커밋 시점에 맞춘다.
  const stateRef = useRef(state);
  useLayoutEffect(() => {
    stateRef.current = state;
  }, [state]);
  const lifecycle = adapter.lifecycle;

  const [scope] = useState(createSessionScope);

  // 세션 종료 구독을 브리지 연결보다 먼저 한다(effect는 선언 순서대로 실행된다).
  useEffect(
    () =>
      scope.subscribeSessionLost((epoch, reason) => {
        dispatch({ type: 'SESSION_LOST', epoch, reason });
        onSessionLost?.();
      }),
    [scope, onSessionLost],
  );

  const seqRef = useRef(0);
  const activeRef = useRef<ActiveInit | null>(null);
  // 초기화가 결과(인증·미인증)로 끝났는지. 끝난 뒤에는 다시 초기화하지 않는다(FE-D016, Reducer 세대와 scope 세대 일치 유지).
  const initDoneRef = useRef(false);
  const lastCheckRef = useRef(0);

  /** 인증 상태에서 끝난 확인 결과를 반영한다. 계속 쓸 수 있으면 true(FE-D048·FE-D049·FE-D050). */
  const applyInUse = useCallback(
    (result: CheckResult, epoch: number): boolean => {
      if (!lifecycle || scope.currentEpoch() !== epoch || !scope.isAuthenticated()) return false;
      const end = (reason: SessionEndReason) => scope.endSession(epoch, reason);
      switch (result.type) {
        case 'authenticated': {
          // memberId가 다른 경우는 확인 절차가 이미 재인증 필요로 돌려준다. 여기서는 같은 회원의 role 변경만 반영한다(FE-D050).
          const current = asPrincipal(stateRef.current.status === 'authenticated' ? stateRef.current.principal : null);
          if (current !== null && current.role !== result.principal.role) {
            dispatch({ type: 'PRINCIPAL_UPDATED', epoch, principal: result.principal as P });
          }
          return true;
        }
        case 'unauthenticated':
          if (end(result.reason) && result.broadcast) lifecycle.post({ type: 'session-lost', reason: result.reason });
          return false;
        case 'reauthRequired':
          lifecycle.markers.setReauthRequired();
          end('reauthRequired');
          return false;
        case 'refreshUnknown':
        case 'transient':
        case 'canceled':
          // 인증 상태를 유지한다. 그 요청의 실패만 호출 화면이 안내한다.
          return false;
      }
    },
    [lifecycle, scope],
  );

  /** 인증 상태의 현재 세대로 확인 절차를 돌리고 반영한다. 계속 쓸 수 있으면 true(복구·재활성화·로그인 알림 공용). */
  const checkInUse = useCallback(
    async (epoch: number, allowRefresh: boolean): Promise<boolean> => {
      if (!lifecycle || !scope.isAuthenticated() || scope.currentEpoch() !== epoch) return false;
      lastCheckRef.current = Date.now();
      const principal = asPrincipal(stateRef.current.status === 'authenticated' ? stateRef.current.principal : null);
      const result = await lifecycle.check({
        epoch,
        ...(principal === null ? {} : { expectedMemberId: principal.memberId }),
        ...(allowRefresh ? {} : { allowRefresh: false }),
      });
      return applyInUse(result, epoch);
    },
    [lifecycle, scope, applyInUse],
  );

  /** 재활성화 확인: 401이면 Refresh 절차까지 한다(FE-D051 (2)). */
  const recheck = useCallback(() => void checkInUse(scope.currentEpoch(), true), [checkInUse, scope]);

  // 미인증 탭은 세대가 오르지 않으므로, 확인 도중 온 로그아웃·세션 상실 알림을 이 번호로 따로 센다.
  const endNoticeSeqRef = useRef(0);
  // 초기화 중에는 로그인 알림을 처리하지 않는다. 마지막 종료 알림 뒤에 로그인 알림이 왔는지만 기억해 초기화가 끝난 뒤 확인한다.
  const loginAfterEndNoticeRef = useRef(false);

  /** 미인증(재인증 필요 아님) 탭이 다른 탭 로그인을 알게 됐을 때 `/me`로만 확인해 연다(FE-D051 (1)). */
  const adoptOtherTabLogin = useCallback(async () => {
    if (!lifecycle || !initDoneRef.current || lifecycle.markers.isReauthRequired()) return;
    const epoch = scope.currentEpoch();
    const noticeSeq = endNoticeSeqRef.current;
    const result = await lifecycle.check({ epoch, allowRefresh: false });
    // 서버가 인증 쿠키를 지운 확정 응답(`/me` 403)이면 다른 탭에도 알린다(FE-D051 (1)).
    if (result.type === 'unauthenticated' && result.broadcast) lifecycle.post({ type: 'session-lost', reason: result.reason });
    // 확인 도중 로그아웃·세션 상실 알림이 왔으면 늦게 도착한 `/me` 결과로 인증하지 않는다(Web Locks 미지원 경로 포함).
    if (endNoticeSeqRef.current !== noticeSeq) return;
    if (result.type !== 'authenticated' || scope.currentEpoch() !== epoch || scope.isAuthenticated()) return;
    if (!scope.markAuthenticated(epoch)) return;
    dispatch({ type: 'LOGIN_SUCCEEDED', epoch, principal: result.principal as P });
  }, [lifecycle, scope]);

  /** 다른 탭 로그인 알림: 인증 탭은 `/me`로 주체를 맞추고(재인증 필요 표시와 무관), 미인증 탭은 `/me`만 확인해 연다(FE-D049 (4), FE-D051 (1)). */
  const handleOtherTabLogin = useCallback(() => {
    if (scope.isAuthenticated()) void checkInUse(scope.currentEpoch(), false);
    else void adoptOtherTabLogin();
  }, [scope, checkInUse, adoptOtherTabLogin]);

  const onChannelMessage = useCallback(
    (message: AuthMessage) => {
      if (!lifecycle) return;
      const epoch = scope.currentEpoch();
      switch (message.type) {
        case 'logout':
          endNoticeSeqRef.current += 1;
          loginAfterEndNoticeRef.current = false;
          scope.endSession(epoch, 'signedOut');
          return;
        case 'session-lost':
          endNoticeSeqRef.current += 1;
          loginAfterEndNoticeRef.current = false;
          // 재인증 필요 탭은 미인증이라 endSession이 아무것도 하지 않고, 표시도 지우지 않는다.
          scope.endSession(epoch, message.reason);
          return;
        case 'login':
          if (!initDoneRef.current) loginAfterEndNoticeRef.current = true;
          else handleOtherTabLogin();
          return;
      }
    },
    [lifecycle, scope, handleOtherTabLogin],
  );

  // 브리지는 하나만 붙는다. StrictMode의 effect 재실행도 해제 → 연결로 짝을 맞춘다(FE-T014).
  useEffect(() => {
    const bridge: AuthBridge = {
      currentEpoch: () => scope.currentEpoch(),
      sessionSignal: (epoch) => scope.sessionSignal(epoch),
      async recoverSession(epoch) {
        if (!lifecycle) {
          // 생명주기가 없는 어댑터(테스트 가안 등)는 FE-04까지처럼 세션 상실로 처리한다.
          scope.reportSessionLost(epoch);
          return 'unavailable';
        }
        return (await checkInUse(epoch, true)) ? 'usable' : 'unavailable';
      },
    };
    // 화면 요청의 인증 쿠키 잠금(FE-D061). 생명주기가 없는 어댑터에는 두지 않는다(잠금 요청은 보내지 않는다).
    if (lifecycle) {
      bridge.runWithAuthLock = <T,>(send: AuthLockedSend<T>, signal: AbortSignal | undefined) =>
        lifecycle.runExclusive(async (lockSignal) => {
          // 잠금을 기다리는 동안 인증이 끝났으면 보내지 않는다. 세대 비교는 공통 Client가 한다.
          if (!scope.isAuthenticated()) throw new ApiError({ kind: 'canceled' }, { beforeSend: true });
          return send(lockSignal);
        }, signal);
    }
    return client.attachAuthBridge(bridge);
  }, [client, scope, lifecycle, checkInUse]);

  // 탭 간 채널과 세대 연결(FE-D051). 언마운트 때 닫는다.
  useEffect(() => lifecycle?.attach(scope, onChannelMessage), [lifecycle, scope, onChannelMessage]);

  // 탭 재활성화·BFCache 복원 확인(FE-D051 (2)).
  useEffect(() => {
    if (!lifecycle) return;
    const onVisibility = () => {
      if (document.visibilityState !== 'visible') return;
      if (Date.now() - lastCheckRef.current < VISIBILITY_RECHECK_MS) return;
      recheck();
    };
    const onPageShow = (event: PageTransitionEvent) => {
      if (event.persisted) recheck();
    };
    document.addEventListener('visibilitychange', onVisibility);
    window.addEventListener('pageshow', onPageShow);
    return () => {
      document.removeEventListener('visibilitychange', onVisibility);
      window.removeEventListener('pageshow', onPageShow);
    };
  }, [lifecycle, recheck]);

  const cancelActive = useCallback(() => {
    const active = activeRef.current;
    if (active === null) return;
    clearTimeout(active.timer);
    active.controller.abort();
    activeRef.current = null;
  }, []);

  // 초기화 설정 토큰. adapter·deadlineMs·scope 중 하나라도 바뀌면 새 토큰이 되고, 커밋 시점(layout 단계)에 현재 토큰으로 기록한다.
  // 이전 토큰으로 시작한 요청은 새 설정이 커밋된 뒤에는 — passive effect가 취소하기 전이라도 — 결과를 반영하지 않는다.
  // layout cleanup에서 취소하지 않는다: Suspense·Activity가 화면을 숨기면 layout cleanup만 실행되어 초기화가 멈출 수 있다.
  const initConfig = useMemo(() => ({ adapter, deadlineMs, scope }), [adapter, deadlineMs, scope]);
  const committedConfigRef = useRef(initConfig);
  useLayoutEffect(() => {
    committedConfigRef.current = initConfig;
  }, [initConfig]);

  const startInit = useCallback(
    (type: 'INIT_STARTED' | 'INIT_RETRY') => {
      const { adapter, deadlineMs, scope } = initConfig;
      // 초기화가 끝난 뒤 adapter 등이 바뀌어 effect가 다시 돌아도 재초기화하지 않는다.
      // Reducer는 initializing이 아니면 결과를 버리지만 scope는 세대를 올려 둘이 어긋나기 때문이다.
      if (initDoneRef.current) return;
      cancelActive();
      seqRef.current += 1;
      const id = seqRef.current;
      const epoch = scope.currentEpoch();
      const noticeSeq = endNoticeSeqRef.current;
      const controller = new AbortController();
      const isActive = () => activeRef.current?.id === id && committedConfigRef.current === initConfig;
      const finish = () => {
        if (!isActive()) return false;
        clearTimeout(activeRef.current?.timer);
        activeRef.current = null;
        return true;
      };

      const timer = setTimeout(() => {
        if (!finish()) return;
        controller.abort();
        dispatch({ type: 'INIT_FAILED', requestId: id, epoch, error: { kind: 'deadline' } });
      }, deadlineMs);
      activeRef.current = { id, controller, timer };
      dispatch({ type, requestId: id, epoch });
      lastCheckRef.current = Date.now();

      adapter.initialize({ signal: controller.signal, epoch }).then(
        (result) => {
          if (!finish()) return; // 취소·Deadline 뒤 늦게 온 결과는 반영하지 않는다
          // 확인 도중 로그아웃·세션 상실 알림이 왔으면 늦게 도착한 인증 결과로 복원하지 않는다(Web Locks 미지원 경로 포함).
          if (result.authenticated && endNoticeSeqRef.current !== noticeSeq) {
            initDoneRef.current = true;
            dispatch({ type: 'INIT_SUCCEEDED', requestId: id, epoch, result: { authenticated: false } });
            return;
          }
          if (result.authenticated && !scope.markAuthenticated(epoch)) {
            // 시작 세대가 바뀌었다(현재 구조에서는 도달하지 않는다). 로딩에 남지 않도록 오류로 끝낸다.
            dispatch({ type: 'INIT_FAILED', requestId: id, epoch, error: { kind: 'unexpected' } });
            return;
          }
          initDoneRef.current = true;
          dispatch({ type: 'INIT_SUCCEEDED', requestId: id, epoch, result });
        },
        (error: unknown) => {
          if (!isActive()) return;
          const outcome = classifyInitFailure(error);
          // 우리가 취소하지 않았는데 취소로 끝난 경우: 타이머를 남겨 Deadline이 initError로 바꾼다.
          if (outcome.type === 'ignore') return;
          finish();
          if (outcome.type === 'unauthenticated') initDoneRef.current = true;
          dispatch(
            outcome.type === 'unauthenticated'
              ? { type: 'INIT_SUCCEEDED', requestId: id, epoch, result: { authenticated: false } }
              : { type: 'INIT_FAILED', requestId: id, epoch, error: outcome.error },
          );
        },
      );
    },
    [initConfig, cancelActive],
  );

  // 초기화 중 마지막 종료 알림 뒤에 받은 로그인 알림은 초기 결과(인증·미인증)가 커밋된 뒤 한 번 처리한다(FE-D051 (1)).
  // 커밋 뒤라 인증 탭의 확인은 초기 결과의 principal과 비교한다. 종료 알림만 받았으면 표시가 없어 다시 확인하지 않는다.
  useEffect(() => {
    if (state.status === 'initializing' || !loginAfterEndNoticeRef.current) return;
    loginAfterEndNoticeRef.current = false;
    handleOtherTabLogin();
  }, [state.status, handleOtherTabLogin]);

  useEffect(() => {
    startInit('INIT_STARTED');
    return cancelActive;
  }, [startInit, cancelActive]);

  const retry = useCallback(() => {
    // 진행 중인 재시도가 있으면 동기적으로 막는다. 렌더 전 같은 retry가 두 번 불려도 요청 ID가 Reducer와 어긋나지 않는다.
    if (activeRef.current !== null) return;
    if (state.status === 'initializing' && state.initError !== null) startInit('INIT_RETRY');
  }, [state, startInit]);

  const completeLogin = useCallback(
    (principal: unknown) => {
      // 초기화 결과가 나기 전에는 열지 않는다(Reducer도 initializing에서는 반영하지 않는다).
      if (!initDoneRef.current) return false;
      const epoch = scope.currentEpoch();
      // scope가 먼저 세대를 올려 이전 세대 session 요청을 취소하고, Reducer는 같은 직전 세대로 전이한다.
      if (!scope.markAuthenticated(epoch)) return false;
      dispatch({ type: 'LOGIN_SUCCEEDED', epoch, principal: principal as P });
      if (lifecycle) {
        // 명시적 로그인·OTP 성공에서만 두 표시를 지운다(FE-D048 (5)·FE-D049 (4)).
        lifecycle.markers.clearReauthRequired();
        lifecycle.markers.clearRefreshState();
        lifecycle.post({ type: 'login' });
      }
      return true;
    },
    [scope, lifecycle],
  );

  /**
   * 서버가 세션 종료를 확인한 뒤의 인증 상태 전환(FE-D052·FE-D077 공통): 결과 불명 표시 해제 → 요청을 시작한 세대의
   * 미인증 전환(세대가 다르면 endSession이 무시) → 다른 탭 로그아웃 알림. 요청은 보내지 않는다. 서버가 이 브라우저의 쿠키를
   * 지운 것은 확정이므로 기존 로그아웃처럼 표시 해제와 알림은 전환 여부와 관계없이 한다.
   */
  const finishSignOut = useCallback(
    (epoch: number, reason: 'signedOut' | ServerSignOutReason): boolean => {
      if (!lifecycle) return false;
      lifecycle.markers.clearRefreshState();
      const ended = scope.endSession(epoch, reason);
      lifecycle.post({ type: 'logout' });
      return ended;
    },
    [lifecycle, scope],
  );

  const logoutPendingRef = useRef(false);
  const logout = useCallback(async (): Promise<LogoutResult> => {
    if (logoutPendingRef.current) return 'busy';
    // 생명주기가 없는 어댑터(테스트 가안)는 로그아웃할 수 없다.
    if (!lifecycle || !scope.isAuthenticated()) return 'failed';
    logoutPendingRef.current = true;
    const epoch = scope.currentEpoch();
    try {
      const outcome = await lifecycle.logout();
      if (!outcome.ok) return 'failed';
      finishSignOut(epoch, 'signedOut');
      return 'signedOut';
    } finally {
      logoutPendingRef.current = false;
    }
  }, [lifecycle, scope, finishSignOut]);

  // 모든 기기 로그아웃·회원 탈퇴는 요청을 시작한 세대가 그대로 인증 상태일 때만 전환한다. 이전 세대 응답으로 지금 세션을
  // 끝내거나 알림을 보내지 않는다(FE-D077 (2)·FE-D084, 기존 Auth Epoch 검증 유지).
  const completeSignOutAll = useCallback(
    (epoch: number, reason: ServerSignOutReason = 'signedOutAll'): boolean => {
      if (!lifecycle || !scope.isAuthenticated() || scope.currentEpoch() !== epoch) return false;
      return finishSignOut(epoch, reason);
    },
    [lifecycle, scope, finishSignOut],
  );

  const reportSessionEnd = useCallback(
    (epoch: number, reason: ReportedSessionEnd): boolean => {
      // 이전 세대의 응답·오류로 현재 세션을 끝내지 않는다(FE-D057 (3)).
      if (!scope.isAuthenticated() || scope.currentEpoch() !== epoch) return false;
      if (reason === 'reauthRequired') {
        lifecycle?.markers.setReauthRequired();
        return scope.endSession(epoch, 'reauthRequired');
      }
      const ended = scope.endSession(epoch, 'accountDisabled');
      // `/me` 403과 같은 세션 종료 확정이다: 결과 불명 표시를 지우고(FE-D048 (5)) 다른 탭에도 알린다(FE-D051 (1)).
      if (ended) {
        lifecycle?.markers.clearRefreshState();
        lifecycle?.post({ type: 'session-lost', reason: 'accountDisabled' });
      }
      return ended;
    },
    [scope, lifecycle],
  );

  const verifyOtp = useMemo(() => (lifecycle ? (code: string, signal?: AbortSignal) => lifecycle.verifyOtp(code, signal) : undefined), [lifecycle]);

  const value = useMemo<AuthContextValue>(
    () => ({ state, retry, completeLogin, logout, completeSignOutAll, reportSessionEnd, ...(verifyOtp === undefined ? {} : { verifyOtp }) }),
    [state, retry, completeLogin, logout, completeSignOutAll, reportSessionEnd, verifyOtp],
  );
  return <AuthContext value={value}>{children}</AuthContext>;
}
