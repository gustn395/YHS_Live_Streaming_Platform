import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import type { AuthAdapter, AuthLifecycle, LogoutOutcome } from './authAdapter';
import { openAuthChannel, type AuthChannelHandle, type AuthMessage } from './authChannel';
import { createAuthLock } from './authLock';
import { createAuthMarkers, type AuthMarkers } from './authMarkers';
import { AuthInitFailure } from './authInitFailure';
import type { InitResult } from './authState';
import { logoutRequest, verifyOtpCode, type AuthPrincipal } from './memberAuthApi';
import { createRefreshCoordinator } from './refreshCoordinator';

export { AuthInitFailure };

interface Dependencies {
  client: ApiClient;
  /** navigator.locks. 없으면 FE-D046 (5)의 미지원 환경 규칙을 쓴다. */
  locks: Pick<LockManager, 'request'> | undefined;
  Channel?: typeof BroadcastChannel | undefined;
  markers?: AuthMarkers;
  /** 잠금 대기 상한(ms). 테스트만 바꾼다. 기본은 FE-D046 (4)의 30초. */
  lockWaitMs?: number;
}

/**
 * 운영 인증 어댑터(FE-D045). 앱 시작 때 재인증 필요 표시를 먼저 보고(FE-D049), 없으면 인증 확인 절차로 복원한다.
 * 로그아웃·OTP 확인은 공통 잠금 안에서 보낸다(FE-D046). Web Locks가 없으면 둘 다 잠금 없이 보낸다(명시적 요청은 허용).
 */
export function createMemberAuthAdapter(dependencies: Dependencies): AuthAdapter<AuthPrincipal> & {
  lifecycle: AuthLifecycle;
} {
  const { client, locks, Channel, markers = createAuthMarkers() } = dependencies;
  // Channel을 넘기지 않으면 브라우저의 BroadcastChannel을 쓴다(테스트는 가짜를 넘긴다).
  const hasChannelOption = 'Channel' in dependencies;
  const lock = createAuthLock(dependencies.lockWaitMs === undefined ? { locks } : { locks, waitMs: dependencies.lockWaitMs });
  let scope: { currentEpoch(): number } | null = null;
  let channel: AuthChannelHandle | null = null;
  const coordinator = createRefreshCoordinator({ client, lock, markers, currentEpoch: () => scope?.currentEpoch() ?? 0 });

  const post = (message: AuthMessage) => channel?.post(message);

  async function exclusive<T>(fn: (signal: AbortSignal | undefined) => Promise<T>, signal: AbortSignal | undefined): Promise<T> {
    const outcome = await lock.run((held) => fn(held.signal), withSignal(signal));
    switch (outcome.status) {
      case 'acquired':
        return outcome.value;
      case 'unsupported':
        return fn(signal);
      case 'aborted':
        throw new ApiError({ kind: 'canceled' });
      case 'wait-timeout':
        // 요청을 보내지 않았다. 화면은 전송 실패로 안내하고 다시 시도하게 한다.
        throw new ApiError({ kind: 'timeout' });
    }
  }

  const lifecycle: AuthLifecycle = {
    attach(nextScope, onMessage) {
      scope = nextScope;
      const opened = openAuthChannel(onMessage, hasChannelOption ? { Channel } : {});
      channel = opened;
      return () => {
        opened.close();
        if (channel === opened) channel = null;
        if (scope === nextScope) scope = null;
      };
    },
    check: (options) => coordinator.check(options),
    post,
    markers,
    verifyOtp: (code, signal) => exclusive((s) => verifyOtpCode(client, code, s), signal),
    async runExclusive(fn, signal) {
      const outcome = await lock.run((held) => fn(held.signal), withSignal(signal));
      switch (outcome.status) {
        case 'acquired':
          return outcome.value;
        case 'unsupported':
          return fn(undefined);
        case 'aborted':
          throw new ApiError({ kind: 'canceled' }, { beforeSend: true });
        case 'wait-timeout':
          // 대기 초과와 잠금 획득 예외(authLock이 같은 결과로 돌려줌)다. 요청을 보내지 않았다(FE-D046 (4)의 일시 장애).
          throw new ApiError({ kind: 'timeout' }, { beforeSend: true });
      }
    },
    async logout(signal): Promise<LogoutOutcome> {
      try {
        await exclusive((s) => logoutRequest(client, s), signal);
        return { ok: true };
      } catch (error) {
        if (error instanceof ApiError && error.failure.kind === 'canceled') return { ok: false, reason: 'canceled' };
        return { ok: false, reason: 'failed' };
      }
    },
  };

  return {
    lifecycle,
    async initialize({ epoch }): Promise<InitResult<AuthPrincipal>> {
      if (markers.isReauthRequired()) return { authenticated: false, reason: 'reauthRequired' };
      const result = await coordinator.check({ epoch });
      switch (result.type) {
        case 'authenticated':
          return { authenticated: true, principal: result.principal };
        case 'unauthenticated':
          if (result.broadcast) post({ type: 'session-lost', reason: result.reason });
          return result.reason === 'accountDisabled' ? { authenticated: false, reason: 'accountDisabled' } : { authenticated: false };
        case 'reauthRequired':
          markers.setReauthRequired();
          return { authenticated: false, reason: 'reauthRequired' };
        case 'refreshUnknown':
          throw new AuthInitFailure({ kind: 'refresh-unknown' });
        case 'transient':
          if (result.failure.kind === 'lock-timeout') throw new AuthInitFailure({ kind: 'lock-timeout' });
          throw new ApiError(result.failure);
        case 'canceled':
          throw new ApiError({ kind: 'canceled' });
      }
    },
  };
}
