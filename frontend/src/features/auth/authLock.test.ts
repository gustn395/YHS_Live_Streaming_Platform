import { afterEach, describe, expect, it, vi } from 'vitest';
import { createFakeLocks } from '../../test/fakeLocks';
import { AUTH_LOCK_HOLD_MS, AUTH_LOCK_NAME, AUTH_LOCK_WAIT_MS, createAuthLock } from './authLock';

afterEach(() => {
  vi.useRealTimers();
});

function deferred<T = void>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((r) => (resolve = r));
  return { promise, resolve };
}

describe('공통 인증 잠금(FE-D046, FE-T042)', () => {
  it('시간 예산 상수는 대기 30초·보유 25초다', () => {
    expect(AUTH_LOCK_WAIT_MS).toBe(30_000);
    expect(AUTH_LOCK_HOLD_MS).toBe(25_000);
  });

  it('같은 이름의 잠금으로 한 번에 하나씩 실행한다', async () => {
    const locks = createFakeLocks();
    const lock = createAuthLock({ locks });
    const order: string[] = [];
    const gate = deferred();
    const first = lock.run(async () => {
      order.push('a:start');
      await gate.promise;
      order.push('a:end');
      return 'a';
    });
    const second = lock.run(async () => {
      order.push('b');
      return 'b';
    });
    await Promise.resolve();
    expect(((await locks.query()).pending ?? []).map((p) => p.name)).toEqual([AUTH_LOCK_NAME]);
    gate.resolve();
    expect(await first).toEqual({ status: 'acquired', value: 'a' });
    expect(await second).toEqual({ status: 'acquired', value: 'b' });
    expect(order).toEqual(['a:start', 'a:end', 'b']);
  });

  it('잠금을 쥔 절차 안의 호출은 다시 얻지 않는다(중첩 없음)', async () => {
    const locks = createFakeLocks();
    const lock = createAuthLock({ locks });
    const outcome = await lock.run(async (held) => {
      const inner = await lock.run(async () => 'inner', { held });
      return inner;
    });
    expect(outcome).toEqual({ status: 'acquired', value: { status: 'acquired', value: 'inner' } });
    expect(locks.requests).toHaveLength(1);
  });

  it('steal·ifAvailable을 쓰지 않고 exclusive로 요청한다', async () => {
    const locks = createFakeLocks();
    await createAuthLock({ locks }).run(async () => undefined);
    expect(locks.requests[0]).toMatchObject({ mode: 'exclusive' });
    expect(locks.requests[0]?.steal).toBeUndefined();
    expect(locks.requests[0]?.ifAvailable).toBeUndefined();
  });

  it('대기 상한을 넘으면 fn을 실행하지 않고 wait-timeout', async () => {
    vi.useFakeTimers();
    const locks = createFakeLocks();
    const lock = createAuthLock({ locks });
    const gate = deferred();
    void lock.run(() => gate.promise);
    const fn = vi.fn(async () => 'never');
    const waiting = lock.run(fn);
    await vi.advanceTimersByTimeAsync(AUTH_LOCK_WAIT_MS);
    expect(await waiting).toEqual({ status: 'wait-timeout' });
    expect(fn).not.toHaveBeenCalled();
    gate.resolve();
  });

  it('보유 상한을 넘으면 fn에 넘긴 signal이 abort된다', async () => {
    vi.useFakeTimers();
    const lock = createAuthLock({ locks: createFakeLocks() });
    let signal: AbortSignal | undefined;
    const running = lock.run(
      (held) =>
        new Promise((_, reject) => {
          signal = held.signal;
          held.signal.addEventListener('abort', () => reject(new Error('held aborted')));
        }),
    );
    const rejected = expect(running).rejects.toThrow('held aborted');
    await vi.advanceTimersByTimeAsync(AUTH_LOCK_HOLD_MS - 1);
    expect(signal?.aborted).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    expect(signal?.aborted).toBe(true);
    await rejected;
  });

  it('호출자가 대기를 취소하면 aborted', async () => {
    const locks = createFakeLocks();
    const lock = createAuthLock({ locks });
    const gate = deferred();
    void lock.run(() => gate.promise);
    const controller = new AbortController();
    const waiting = lock.run(async () => 'never', { signal: controller.signal });
    controller.abort();
    expect(await waiting).toEqual({ status: 'aborted' });
    gate.resolve();
  });

  it('Web Locks가 없으면 unsupported이고 fn을 실행하지 않는다', async () => {
    const lock = createAuthLock({ locks: undefined });
    const fn = vi.fn(async () => 'x');
    expect(lock.supported).toBe(false);
    expect(await lock.run(fn)).toEqual({ status: 'unsupported' });
    expect(fn).not.toHaveBeenCalled();
  });
});
