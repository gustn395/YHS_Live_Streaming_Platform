// @vitest-environment node
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { waitForObjectRemoval, waitForPublished } from './recordingWait';

/** 실제 녹화의 처리와 물리 삭제를 기다리는 판정(FE-D265, FE-D266). 시간은 가짜 시계로만 흐른다. */
beforeEach(() => void vi.useFakeTimers());
afterEach(() => void vi.useRealTimers());

/** 가짜 시계를 끝까지 돌려 결과를 얻는다. 실패도 값으로 받아 처리되지 않은 거부가 남지 않는다. */
async function settle<T>(promise: Promise<T>): Promise<T | Error> {
  const result = promise.catch((error: unknown) => error as Error);
  await vi.runAllTimersAsync();
  return result;
}

const sequence = <T,>(...values: T[]) => {
  let index = 0;
  return vi.fn(async () => values[Math.min(index++, values.length - 1)]!);
};
const state = (status: string, over: { stopReason?: string; holdReason?: string } = {}) => ({ status, stopReason: null, holdReason: null, ...over });

describe('waitForPublished', () => {
  it('공개될 때까지 기다리고 거친 상태를 돌려준다', async () => {
    const read = sequence(null, state('RECORDING'), state('PROCESSING'), state('PROCESSING'), state('PUBLISHED'));
    const diagnose = vi.fn(async () => '진단');
    expect(await settle(waitForPublished(read, diagnose, 60_000))).toEqual(['없음', 'RECORDING', 'PROCESSING', 'PUBLISHED']);
    expect(diagnose).not.toHaveBeenCalled();
  });

  it.each(['WITHHELD', 'UNAVAILABLE', 'FAILED', 'EXPIRED', 'DELETED'])('%s면 더 기다리지 않고 이유와 내부 단계를 보이며 실패한다', async (status) => {
    const read = sequence(state('PROCESSING'), state(status, { holdReason: 'LOST' }));
    const failure = await settle(waitForPublished(read, async () => 'failed_stage=MERGE', 60_000));
    expect(failure).toBeInstanceOf(Error);
    expect((failure as Error).message).toMatch(new RegExp(`PROCESSING → ${status}.*LOST.*failed_stage=MERGE`, 's'));
    expect(read).toHaveBeenCalledTimes(2);
  });

  it('상한을 넘기면 멈춘 상태와 내부 단계를 보이며 실패한다', async () => {
    const started = Date.now();
    const failure = await settle(waitForPublished(sequence(state('PROCESSING')), async () => 'status=PROCESSED', 10_000));
    expect((failure as Error).message).toMatch(/10초.*PROCESSING.*status=PROCESSED/s);
    expect(Date.now() - started).toBeLessThanOrEqual(12_000);
  });

  it('상태 조회가 실패하면 원래 오류와 거친 상태, 내부 단계를 함께 보인다', async () => {
    const answers = [async () => state('PROCESSING'), async () => Promise.reject(new Error('상태 응답 500'))];
    const failure = await settle(waitForPublished(() => answers.shift()!(), async () => 'status=PROCESSED', 60_000));
    expect((failure as Error).message).toMatch(/PROCESSING.*상태 응답 500.*status=PROCESSED/s);
  });

  it('진단 조회가 실패해도 원래 실패를 가리지 않는다', async () => {
    const failure = await settle(
      waitForPublished(sequence(state('WITHHELD', { holdReason: 'LOST' })), async () => Promise.reject(new Error('docker 없음')), 10_000),
    );
    expect((failure as Error).message).toMatch(/WITHHELD.*LOST.*진단 조회 실패/s);
  });
});

describe('내부 단계 진단의 상한', () => {
  const held = () => sequence(state('WITHHELD', { holdReason: 'LOST' }));

  it('끝나지 않는 진단은 5초에 취소하고 원래 실패를 보인다', async () => {
    const started = Date.now();
    let signal: AbortSignal | undefined;
    const failure = await settle(waitForPublished(held(), (given) => ((signal = given), new Promise<string>(() => undefined)), 60_000));
    expect((failure as Error).message).toMatch(/WITHHELD.*LOST.*진단 조회 실패/s);
    expect(Date.now() - started).toBe(5_000);
    expect(signal?.aborted).toBe(true);
  });

  it('객체 정리의 실패도 끝나지 않는 진단에 막히지 않는다', async () => {
    const failure = await settle(waitForObjectRemoval(sequence(206, 403), Date.now() + 3_600_000, 10_000, () => new Promise<string>(() => undefined)));
    expect((failure as Error).message).toMatch(/206 → 403.*진단 조회 실패/s);
  });

  it.each([
    ['성공', async () => 'status=PROCESSED'],
    ['실패', async () => Promise.reject(new Error('docker 없음'))],
  ])('진단이 상한 전에 %s하면 취소하지 않고 타이머를 남기지 않는다', async (_name, answer) => {
    let signal: AbortSignal | undefined;
    const failure = waitForPublished(held(), (given) => ((signal = given), answer()), 60_000).catch((error: unknown) => error);
    await vi.advanceTimersByTimeAsync(0);
    expect(await failure).toBeInstanceOf(Error);
    expect(vi.getTimerCount()).toBe(0);
    expect(signal?.aborted).toBe(false);
  });
});

describe('waitForObjectRemoval', () => {
  const far = () => Date.now() + 3_600_000;

  it('정상 접근되던 객체가 404가 되면 끝난다', async () => {
    expect(await settle(waitForObjectRemoval(sequence(206, 206, 404), far(), 60_000, async () => 'purgedAt=null'))).toEqual([206, 404]);
  });

  it.each([[403], [500], [503], [null]])('%s는 삭제로 보지 않고 상한에서 실패한다', async (answer) => {
    const failure = await settle(waitForObjectRemoval(sequence<number | null>(206, answer), far(), 10_000, async () => 'purgedAt=null'));
    expect(failure).toBeInstanceOf(Error);
    expect((failure as Error).message).toContain(answer === null ? '응답 없음' : String(answer));
    expect((failure as Error).message).toContain('purgedAt=null');
  });

  it('서명이 만료된 뒤의 404는 삭제의 근거로 쓰지 않는다', async () => {
    const failure = await settle(waitForObjectRemoval(sequence(206, 206, 206, 206, 404), Date.now() + 5_000, 60_000, async () => 'purgedAt=null'));
    expect((failure as Error).message).toMatch(/만료.*purgedAt=null/s);
  });
});
