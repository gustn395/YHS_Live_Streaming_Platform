/** 인증 쿠키를 바꿀 수 있는 요청이 함께 쓰는 잠금 이름(FE-D046). */
export const AUTH_LOCK_NAME = 'yhs-auth';
/** 잠금 대기 상한(FE-D046 (4)). */
export const AUTH_LOCK_WAIT_MS = 30_000;
/** 잠금 보유 상한. 넘으면 안쪽 요청을 abort한다(FE-D046 (4)). */
export const AUTH_LOCK_HOLD_MS = 25_000;

/** 잠금을 쥔 절차의 표지. 안쪽 호출에 넘기면 잠금을 다시 얻지 않는다. signal은 보유 상한·호출자 취소에 abort된다. */
export interface HeldLock {
  readonly signal: AbortSignal;
}

export type LockOutcome<T> =
  | { status: 'acquired'; value: T }
  | { status: 'wait-timeout' }
  | { status: 'aborted' }
  | { status: 'unsupported' };

export interface AuthLock {
  readonly supported: boolean;
  /** fn이 던지면 그대로 던진다(잠금은 풀린다). */
  run<T>(fn: (held: HeldLock) => Promise<T>, options?: { signal?: AbortSignal; held?: HeldLock }): Promise<LockOutcome<T>>;
}

interface AuthLockOptions {
  locks: Pick<LockManager, 'request'> | undefined;
  waitMs?: number;
  holdMs?: number;
}

/**
 * Web Locks 래퍼. 다른 탭의 잠금을 빼앗지(steal) 않고, 잠금 없이 실행하는 우회 경로를 두지 않는다.
 * Web Locks가 없으면 unsupported를 돌려주고, 잠금 없이 해도 되는 요청인지는 호출자가 FE-D046 (5)로 정한다.
 * abort는 FE의 기다림만 끊고 서버 작업의 취소를 보장하지 않는다(FE-D011).
 */
export function createAuthLock({ locks, waitMs = AUTH_LOCK_WAIT_MS, holdMs = AUTH_LOCK_HOLD_MS }: AuthLockOptions): AuthLock {
  return {
    supported: locks !== undefined,

    async run<T>(fn: (held: HeldLock) => Promise<T>, options: { signal?: AbortSignal; held?: HeldLock } = {}): Promise<LockOutcome<T>> {
      if (options.held !== undefined) return { status: 'acquired', value: await fn(options.held) };
      if (locks === undefined) return { status: 'unsupported' };
      const external = options.signal;
      if (external?.aborted) return { status: 'aborted' };

      const waitController = new AbortController();
      const waitTimer = setTimeout(() => waitController.abort(new DOMException('wait timeout', 'TimeoutError')), waitMs);
      const onExternalAbort = () => waitController.abort(external?.reason);
      external?.addEventListener('abort', onExternalAbort, { once: true });

      let acquired = false;
      try {
        const value = await locks.request(AUTH_LOCK_NAME, { mode: 'exclusive', signal: waitController.signal }, async () => {
          acquired = true;
          clearTimeout(waitTimer);
          external?.removeEventListener('abort', onExternalAbort);
          const holdController = new AbortController();
          const holdTimer = setTimeout(() => holdController.abort(new DOMException('hold timeout', 'TimeoutError')), holdMs);
          const onAbortWhileHeld = () => holdController.abort(external?.reason);
          external?.addEventListener('abort', onAbortWhileHeld, { once: true });
          try {
            return await fn({ signal: holdController.signal });
          } finally {
            clearTimeout(holdTimer);
            external?.removeEventListener('abort', onAbortWhileHeld);
          }
        });
        return { status: 'acquired', value: value as T };
      } catch (error) {
        // 잠금을 얻기 전에 끝났으면 대기 취소다(시간 초과 또는 호출자 취소). 얻은 뒤의 오류는 fn의 오류다.
        if (!acquired) return external?.aborted ? { status: 'aborted' } : { status: 'wait-timeout' };
        throw error;
      } finally {
        clearTimeout(waitTimer);
        external?.removeEventListener('abort', onExternalAbort);
      }
    },
  };
}
