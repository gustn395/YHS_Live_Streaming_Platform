import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createReconnector, MAX_FAILURES, retryDelay, STABLE_MS, type AttemptEvents, type ReconnectPhase } from './chatReconnect';

// FE-T107·FE-D164: 간격, 시도·타이머 각 하나, 보류, 중단, 늦은 콜백.
interface Attempt extends AttemptEvents {
  first: boolean;
  cancel: ReturnType<typeof vi.fn>;
}

function setup() {
  const attempts: Attempt[] = [];
  const phases: ReconnectPhase[] = [];
  const env = { blocked: false };
  const reconnector = createReconnector({
    attempt: (first, events) => {
      const cancel = vi.fn();
      attempts.push({ first, ...events, cancel });
      return cancel;
    },
    blocked: () => env.blocked,
    onPhase: (phase) => phases.push(phase),
    random: () => 1,
  });
  reconnector.start();
  const last = () => attempts.at(-1)!;
  const block = (blocked: boolean) => {
    env.blocked = blocked;
    reconnector.environmentChanged();
  };
  /** 실패시키고 다음 시도가 시작될 때까지 시간을 보낸다. */
  const failAndWait = () => {
    last().failed();
    vi.advanceTimersByTime(30_000);
  };
  return { reconnector, attempts, phases, env, last, block, failAndWait };
}

beforeEach(() => {
  vi.useFakeTimers();
});
afterEach(() => {
  vi.useRealTimers();
});

describe('retryDelay', () => {
  it('1·2·4·8·16초, 이후 30초다', () => {
    expect([1, 2, 3, 4, 5, 6, 9].map((n) => retryDelay(n, () => 1))).toEqual([1_000, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000]);
  });

  it('실제 대기는 50%에서 100% 사이다', () => {
    expect(retryDelay(3, () => 0)).toBe(2_000);
    expect(retryDelay(3, () => 0.5)).toBe(3_000);
  });
});

describe('createReconnector', () => {
  it('실패하면 간격을 두고 다시 시도한다. 첫 시도인지 알려 준다', () => {
    const { attempts, last, phases } = setup();
    expect(attempts).toHaveLength(1);
    last().failed();
    vi.advanceTimersByTime(999);
    expect(attempts).toHaveLength(1);
    vi.advanceTimersByTime(1);
    expect(attempts.map((a) => a.first)).toEqual([true, false]);
    expect(phases[0]).toBe('connecting');
    expect(new Set(phases.slice(1))).toEqual(new Set(['reconnecting']));
  });

  it('실패한 시도를 정리하고, 그 시도의 늦은 콜백은 새 시도와 횟수를 바꾸지 않는다', () => {
    const { attempts, phases } = setup();
    const old = attempts[0]!;
    old.failed();
    expect(old.cancel).toHaveBeenCalledTimes(1);
    vi.advanceTimersByTime(1_000);
    old.failed();
    old.connected();
    expect(phases.at(-1)).toBe('reconnecting');
    attempts[1]!.failed();
    vi.advanceTimersByTime(1_999);
    expect(attempts).toHaveLength(2);
    vi.advanceTimersByTime(1);
    expect(attempts).toHaveLength(3);
  });

  it('연결이 30초 유지된 뒤에만 횟수를 되돌린다', () => {
    const { attempts, last, failAndWait } = setup();
    failAndWait();
    failAndWait();
    last().connected();
    vi.advanceTimersByTime(STABLE_MS - 1);
    last().failed();
    vi.advanceTimersByTime(3_999);
    expect(attempts).toHaveLength(3);
    vi.advanceTimersByTime(1);
    expect(attempts).toHaveLength(4);

    last().connected();
    vi.advanceTimersByTime(STABLE_MS);
    last().failed();
    vi.advanceTimersByTime(1_000);
    expect(attempts).toHaveLength(5);
  });

  it('연속 10회 실패하면 멈추고, 탭 복귀·온라인으로는 재개하지 않는다. 버튼으로 다시 시작하면 횟수도 처음부터다', () => {
    const { reconnector, attempts, phases, last, block, failAndWait } = setup();
    for (let i = 0; i < MAX_FAILURES; i += 1) failAndWait();
    expect(attempts).toHaveLength(MAX_FAILURES);
    expect(phases.at(-1)).toBe('stopped');

    block(true);
    block(false);
    expect(attempts).toHaveLength(MAX_FAILURES);

    reconnector.restart();
    expect(attempts).toHaveLength(MAX_FAILURES + 1);
    expect(last().first).toBe(false);
    last().failed();
    vi.advanceTimersByTime(1_000);
    expect(attempts).toHaveLength(MAX_FAILURES + 2);
  });

  it('권한 거부면 바로 멈춘다', () => {
    const { attempts, phases, last } = setup();
    last().denied();
    vi.advanceTimersByTime(60_000);
    expect(attempts).toHaveLength(1);
    expect(phases.at(-1)).toBe('stopped');
  });

  it('탭이 숨었거나 오프라인이면 보류하고, 풀리면 한 번만 바로 시도한다', () => {
    const { reconnector, attempts, last, block } = setup();
    last().failed();
    block(true);
    vi.advanceTimersByTime(60_000);
    expect(attempts).toHaveLength(1);

    block(false);
    reconnector.environmentChanged();
    expect(attempts).toHaveLength(2);
  });

  it('보류가 풀리면 횟수를 되돌린다', () => {
    const { attempts, last, block, failAndWait } = setup();
    failAndWait();
    failAndWait();
    last().failed();
    block(true);
    block(false);
    last().failed();
    vi.advanceTimersByTime(1_000);
    expect(attempts).toHaveLength(5);
  });

  it('보류 중에 끊긴 것은 실패로 세지 않는다', () => {
    const { attempts, last, block, env, phases } = setup();
    env.blocked = true;
    for (let i = 0; i < MAX_FAILURES + 2; i += 1) {
      last().failed();
      env.blocked = false;
      block(false);
      env.blocked = true;
    }
    expect(attempts).toHaveLength(MAX_FAILURES + 3);
    expect(phases).not.toContain('stopped');
  });

  it('정상 연결이나 시도 중에 탭이 돌아와도 새로 시도하지 않고 횟수도 되돌리지 않는다', () => {
    const { attempts, last, block, failAndWait } = setup();
    failAndWait();
    block(true);
    block(false);
    last().connected();
    block(true);
    block(false);
    expect(attempts).toHaveLength(2);
    last().failed();
    vi.advanceTimersByTime(1_999);
    expect(attempts).toHaveLength(2);
    vi.advanceTimersByTime(1);
    expect(attempts).toHaveLength(3);
  });

  it('연결 중에 다시 시작하면 그 연결을 정리하고 하나만 새로 연다. 시도 중에는 무시한다', () => {
    const { reconnector, attempts, last } = setup();
    last().connected();
    reconnector.restart();
    reconnector.restart();
    expect(attempts).toHaveLength(2);
    expect(attempts[0]!.cancel).toHaveBeenCalledTimes(1);
  });

  it('정리하면 시도와 타이머를 남기지 않는다', () => {
    const { reconnector, attempts, last } = setup();
    reconnector.dispose();
    expect(last().cancel).toHaveBeenCalledTimes(1);
    last().failed();
    reconnector.environmentChanged();
    reconnector.restart();
    vi.advanceTimersByTime(60_000);
    expect(attempts).toHaveLength(1);
    expect(vi.getTimerCount()).toBe(0);
  });
});
