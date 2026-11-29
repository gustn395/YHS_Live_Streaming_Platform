/**
 * 테스트 전용 Web Locks 가짜 구현. jsdom에는 navigator.locks가 없다.
 * 같은 이름의 exclusive 잠금만 흉내 낸다: 한 번에 하나, 대기는 요청 순서, signal로 대기 취소(AbortError), steal 기록.
 */
export interface FakeLockManager extends Pick<LockManager, 'request' | 'query'> {
  /** request에 넘긴 옵션 기록(steal 사용 여부 확인용). */
  readonly requests: LockOptions[];
}

interface Waiter {
  name: string;
  start: () => void;
  cancel: (reason: unknown) => void;
}

export function createFakeLocks(): FakeLockManager {
  const held = new Set<string>();
  const queue: Waiter[] = [];
  const requests: LockOptions[] = [];

  const pump = () => {
    for (const waiter of [...queue]) {
      if (held.has(waiter.name)) continue;
      queue.splice(queue.indexOf(waiter), 1);
      waiter.start();
    }
  };

  const request = ((name: string, optionsOrCallback: unknown, maybeCallback?: unknown) => {
    const options = (typeof optionsOrCallback === 'function' ? {} : optionsOrCallback) as LockOptions;
    const callback = (typeof optionsOrCallback === 'function' ? optionsOrCallback : maybeCallback) as (lock: Lock) => unknown;
    requests.push(options);
    return new Promise<unknown>((resolve, reject) => {
      const signal = options.signal;
      if (signal?.aborted) {
        reject(signal.reason ?? new DOMException('aborted', 'AbortError'));
        return;
      }
      const waiter: Waiter = {
        name,
        start: () => {
          signal?.removeEventListener('abort', onAbort);
          held.add(name);
          Promise.resolve()
            .then(() => callback({ name, mode: 'exclusive' } as Lock))
            .then(resolve, reject)
            .finally(() => {
              held.delete(name);
              pump();
            });
        },
        cancel: reject,
      };
      const onAbort = () => {
        const index = queue.indexOf(waiter);
        if (index >= 0) queue.splice(index, 1);
        reject(signal?.reason ?? new DOMException('aborted', 'AbortError'));
      };
      signal?.addEventListener('abort', onAbort, { once: true });
      queue.push(waiter);
      pump();
    });
  }) as LockManager['request'];

  const query = (() =>
    Promise.resolve({
      held: [...held].map((name) => ({ name, mode: 'exclusive' as LockMode, clientId: 'fake' })),
      pending: queue.map((w) => ({ name: w.name, mode: 'exclusive' as LockMode, clientId: 'fake' })),
    })) as LockManager['query'];

  return { request, query, requests };
}
