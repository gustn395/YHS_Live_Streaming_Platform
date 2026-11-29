import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError, type ApiFailure } from '../../shared/api/apiError';
import { isCsrfInvalid, isUnauthenticated } from '../../shared/api/authErrorCodes';
import { ApiRequestError } from '../../shared/api/requestOptions';
import type { AuthLock, HeldLock } from './authLock';
import type { AuthMarkers } from './authMarkers';
import { fetchMe, refreshSession, type AuthPrincipal } from './memberAuthApi';

const MEMBER_ACCOUNT_DISABLED = 'MEMBER_ACCOUNT_DISABLED';
const AUTH_REFRESH_INVALID = 'AUTH_REFRESH_INVALID';
const COMMON_RATE_LIMIT_UNAVAILABLE = 'COMMON_RATE_LIMIT_UNAVAILABLE';

/** 인증 확인 절차의 결과. 상태 전이는 호출자(AuthProvider)가 세대를 확인한 뒤 한다. */
export type CheckResult =
  | { type: 'authenticated'; principal: AuthPrincipal }
  /** 서버가 세션을 끝냈다(인증 쿠키 삭제 확정). broadcast는 세션 상실 알림을 보낼지(FE-D051). */
  | { type: 'unauthenticated'; reason: 'sessionLost' | 'accountDisabled'; broadcast: boolean }
  /** FE-D049 (2)의 세 조건. */
  | { type: 'reauthRequired'; cause: 'refreshUnknown' | 'locksUnsupported' | 'memberMismatch' }
  /** Refresh를 보냈는데 Rotation 여부를 알 수 없다(FE-D048 (4)). 인증 상태는 유지한다. */
  | { type: 'refreshUnknown' }
  /** 일시 장애(FE-D048 (3)). Refresh를 보내지 않았거나 결과가 확정됐다. */
  | { type: 'transient'; failure: ApiFailure | { kind: 'lock-timeout' } }
  /** 세대가 바뀌었거나 호출자가 취소했다. 반영하지 않는다. */
  | { type: 'canceled' };

export interface CheckOptions {
  /** 확인을 시작한 인증 세대. 같은 세대의 확인만 한 절차를 공유한다. */
  epoch: number;
  /** 현재 principal의 memberId. 다르면 재인증 필요(FE-D049). 미인증에서 시작하면 생략한다. */
  expectedMemberId?: number;
  /**
   * false면 `/me` 401에서 Refresh하지 않고 일시 장애로 끝낸다. 다른 탭 로그인 알림의 확인은 `/me`만 한다(FE-D051 (1)).
   * 기본은 true(앱 시작·사용 중 401·재활성화, FE-D045·FE-D047·FE-D051 (2)).
   */
  allowRefresh?: boolean;
}

export interface RefreshCoordinator {
  check(options: CheckOptions): Promise<CheckResult>;
}

interface Dependencies {
  client: ApiClient;
  lock: AuthLock;
  markers: AuthMarkers;
  currentEpoch: () => number;
}

const noop = (): void => undefined;
const failureOf = (error: unknown): ApiFailure => (isApiError(error) ? error.failure : { kind: 'network' });
const codeOf = (failure: ApiFailure) => (failure.kind === 'http' ? failure.problem?.code : undefined);

/** Refresh 실패 분류(FE-D048 (1)·(2)·(4), ④ 계획 Q1=a). */
function classifyRefreshFailure(failure: ApiFailure): 'ended' | 'disabled' | 'transient' | 'unknown' {
  if (failure.kind === 'http') {
    const code = codeOf(failure);
    if (failure.status === 401 && code === AUTH_REFRESH_INVALID) return 'ended';
    if (failure.status === 403 && code === MEMBER_ACCOUNT_DISABLED) return 'disabled';
    if (isCsrfInvalid(failure)) return 'transient';
    if (failure.status === 429) return 'transient';
    if (failure.status === 503 && code === COMMON_RATE_LIMIT_UNAVAILABLE) return 'transient';
    // 500(모든 코드)·503 AUTH_SESSION_STORE_UNAVAILABLE·그 밖의 5xx: 세션 처리 전 실패로 확정할 수 없다.
    if (failure.status >= 500) return 'unknown';
    return 'transient';
  }
  // 전송 전 실패(CSRF 확보 실패 포함)는 호출부가 beforeSend로 먼저 거른다.
  // 전송 뒤 timeout·network·canceled(보유 상한 abort 포함)·2xx 형식 오류
  return 'unknown';
}

/**
 * 인증 확인 절차(FE-D045·FE-D046·FE-D048): 공통 잠금 안에서 `/me` → (401이고 결과 불명 표시 없음) Refresh → `/me`.
 * 같은 탭·같은 세대의 확인은 Promise 하나를 공유한다(single-flight). 잠금 획득 뒤·Refresh 직전·결과 반환 직전에
 * 세대를 비교한다(FE-D050). Web Locks가 없으면 `/me`만 하고 Refresh하지 않는다(FE-D046 (5)).
 */
export function createRefreshCoordinator({ client, lock, markers, currentEpoch }: Dependencies): RefreshCoordinator {
  // 키: `${세대}:${refresh|me}`. 같은 세대·같은 종류의 확인만 Promise를 공유한다.
  const inflight = new Map<string, Promise<CheckResult>>();

  const principalResult = (principal: AuthPrincipal, expected: number | undefined): CheckResult =>
    expected !== undefined && principal.memberId !== expected
      ? { type: 'reauthRequired', cause: 'memberMismatch' }
      : { type: 'authenticated', principal };

  /** Refresh 전·Refresh 성공 뒤의 `/me` 실패 분류. 결과 불명이 아니다. */
  const meFailure = (failure: ApiFailure): CheckResult => {
    if (failure.kind === 'canceled') return { type: 'canceled' };
    if (failure.kind === 'http' && failure.status === 403 && codeOf(failure) === MEMBER_ACCOUNT_DISABLED) {
      markers.clearRefreshState(); // 세션 종료 확정(FE-D048 (5))
      return { type: 'unauthenticated', reason: 'accountDisabled', broadcast: true };
    }
    return { type: 'transient', failure };
  };

  async function locked(options: CheckOptions, held: HeldLock): Promise<CheckResult> {
    const stale = () => currentEpoch() !== options.epoch;
    if (stale()) return { type: 'canceled' };

    let first: AuthPrincipal;
    try {
      first = await fetchMe(client, held.signal);
    } catch (error) {
      const failure = failureOf(error);
      if (!isUnauthenticated(failure)) return meFailure(failure);
      if (options.allowRefresh === false) return { type: 'transient', failure };
      return refreshThenMe(options, held, stale);
    }
    return stale() ? { type: 'canceled' } : principalResult(first, options.expectedMemberId);
  }

  async function refreshThenMe(options: CheckOptions, held: HeldLock, stale: () => boolean): Promise<CheckResult> {
    // 진행 중·결과 불명 표시가 있으면 Refresh를 다시 부르지 않는다(다른 탭이 남긴 것 포함, FE-D048 (5)).
    if (markers.refreshBlocked()) return { type: 'reauthRequired', cause: 'refreshUnknown' };
    if (stale()) return { type: 'canceled' };
    // 보내기 전에 진행 중 표시를 남긴다. 남기지 못하면 보내지 않는다(저장소 실패는 표시 있음으로 본다).
    if (!markers.markRefreshPending()) return { type: 'reauthRequired', cause: 'refreshUnknown' };

    let refreshed: AuthPrincipal;
    try {
      refreshed = await refreshSession(client, held.signal);
    } catch (error) {
      // 전송 전 실패(CSRF 토큰 확보 실패·전송 전 취소, 요청 검증 실패)는 서버 상태가 바뀌지 않았으므로 결과 불명이 아니다.
      // 그 밖의 예상 밖 예외는 서버 상태를 확인하지 못했으므로 아래에서 결과 불명으로 본다.
      if (error instanceof ApiRequestError || (isApiError(error) && error.beforeSend)) {
        markers.clearRefreshState();
        return { type: 'transient', failure: failureOf(error) };
      }
      switch (classifyRefreshFailure(failureOf(error))) {
        case 'ended':
          markers.clearRefreshState();
          return { type: 'unauthenticated', reason: 'sessionLost', broadcast: true };
        case 'disabled':
          markers.clearRefreshState();
          return { type: 'unauthenticated', reason: 'accountDisabled', broadcast: true };
        case 'transient':
          markers.clearRefreshState();
          return { type: 'transient', failure: failureOf(error) };
        case 'unknown':
          markers.markRefreshUnknown();
          return { type: 'refreshUnknown' };
      }
    }
    // Rotation 결과는 확정됐다. Refresh 응답의 주체도 현재 principal과 비교한다(FE-D049 (2)).
    markers.clearRefreshState();
    if (options.expectedMemberId !== undefined && refreshed.memberId !== options.expectedMemberId) {
      return { type: 'reauthRequired', cause: 'memberMismatch' };
    }

    let principal: AuthPrincipal;
    try {
      principal = await fetchMe(client, held.signal);
    } catch (error) {
      return meFailure(failureOf(error));
    }
    return stale() ? { type: 'canceled' } : principalResult(principal, options.expectedMemberId);
  }

  async function unlocked(options: CheckOptions): Promise<CheckResult> {
    try {
      const principal = await fetchMe(client);
      return currentEpoch() !== options.epoch ? { type: 'canceled' } : principalResult(principal, options.expectedMemberId);
    } catch (error) {
      const failure = failureOf(error);
      if (isUnauthenticated(failure)) return { type: 'reauthRequired', cause: 'locksUnsupported' };
      return meFailure(failure);
    }
  }

  async function run(options: CheckOptions): Promise<CheckResult> {
    if (!lock.supported) return unlocked(options);
    const outcome = await lock.run((held) => locked(options, held));
    switch (outcome.status) {
      case 'acquired':
        return outcome.value;
      case 'wait-timeout':
        return { type: 'transient', failure: { kind: 'lock-timeout' } };
      case 'aborted':
        return { type: 'canceled' };
      case 'unsupported':
        return unlocked(options);
    }
  }

  return {
    check(options) {
      const refreshing = options.allowRefresh !== false;
      const keyOf = (allow: boolean) => `${options.epoch}:${allow ? 'refresh' : 'me'}`;
      const key = keyOf(refreshing);
      const existing = inflight.get(key) ?? (refreshing ? undefined : inflight.get(keyOf(true)));
      // Refresh를 허용하지 않는 확인은 같은 세대의 Refresh 허용 확인 결과를 써도 된다. 반대는 안 된다.
      if (existing) return existing;
      // Refresh가 필요한 확인은 진행 중인 `/me` 전용 확인이 끝난 뒤 이어서 실행한다(그 결과를 재사용하지 않음, 잠금 순서 유지).
      const before = refreshing ? inflight.get(keyOf(false)) : undefined;
      // 앞선 확인이 거부돼도 이어서 실행한다.
      const promise = (before ? before.then(noop, noop) : Promise.resolve())
        .then(() => run(options))
        .finally(() => {
          if (inflight.get(key) === promise) inflight.delete(key);
        });
      inflight.set(key, promise);
      return promise;
    },
  };
}
