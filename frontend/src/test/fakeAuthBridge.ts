import type { AuthBridge, AuthLockedSend } from '../shared/api/apiClient';

/**
 * 테스트 전용 인증 브리지. 세대 1로 고정하고, 인증 쿠키 잠금(runWithAuthLock)은 명시적인 가짜로 둔다(FE-D061).
 * lock을 넘기면 그 함수가 잠금 역할을 한다. 기본 가짜 잠금은 보유 signal을 만들어 send에 넘기고 실행 횟수를 센다.
 */
export function createFakeAuthBridge(options: { recover?: AuthBridge['recoverSession']; lock?: NonNullable<AuthBridge['runWithAuthLock']> } = {}) {
  const stats = { lockRuns: 0 };
  const defaultLock = async <T>(send: AuthLockedSend<T>): Promise<T> => {
    stats.lockRuns += 1;
    return send(new AbortController().signal);
  };
  const bridge: AuthBridge = {
    currentEpoch: () => 1,
    sessionSignal: () => new AbortController().signal,
    recoverSession: options.recover ?? (async () => 'unavailable'),
    runWithAuthLock: options.lock ?? defaultLock,
  };
  return { bridge, stats };
}
