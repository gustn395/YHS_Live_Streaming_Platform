import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import type { ChatHistoryPage } from './chatApi';
import { recoverMissed, RECOVERY_LIMIT_MS, RECOVERY_MAX_PAGES } from './chatRecovery';

// FE-T107·FE-D167: after로 100건씩 이어서 조회하고 10페이지·전체 15초에서 멈춘다.
interface Call {
  params: unknown;
  signal: AbortSignal;
  resolve: (page: ChatHistoryPage) => Promise<void>;
  reject: () => Promise<void>;
}
const flush = () => vi.advanceTimersByTimeAsync(0);
const next = (cursor: number | null): ChatHistoryPage => ({ items: [], hasNext: cursor !== null, nextCursor: cursor });

function setup(after = 9) {
  const calls: Call[] = [];
  const client = {
    request: ({ params, signal }: { params: unknown; signal: AbortSignal }) =>
      new Promise((resolve, reject) => {
        calls.push({
          params,
          signal,
          resolve: (page) => (resolve(page), flush().then(() => undefined)),
          reject: () => (reject(new Error('조회 실패')), flush().then(() => undefined)),
        });
      }),
  } as unknown as ApiClient;
  const pages: [number, ChatHistoryPage][] = [];
  const abort = new AbortController();
  const outcome = vi.fn<(value: string) => void>();
  recoverMissed(client, 7, after, abort.signal, (from, page) => pages.push([from, page])).then(outcome, () => outcome('error'));
  return { calls, pages, abort, outcome };
}

beforeEach(() => {
  vi.useFakeTimers();
});
afterEach(() => {
  vi.useRealTimers();
});

describe('recoverMissed', () => {
  it('받은 커서로 이어서 조회하고 끝나면 complete다', async () => {
    const { calls, pages, outcome } = setup();
    await calls[0]!.resolve(next(109));
    await calls[1]!.resolve(next(null));
    expect(calls.map((c) => c.params)).toEqual([
      { after: 9, size: 100 },
      { after: 109, size: 100 },
    ]);
    expect(pages.map(([from]) => from)).toEqual([9, 109]);
    expect(outcome).toHaveBeenCalledWith('complete');
    expect(vi.getTimerCount()).toBe(0);
  });

  it('10페이지를 받아도 남았으면 더 조회하지 않고 exceeded다', async () => {
    const { calls, pages, outcome } = setup();
    for (let i = 0; i < RECOVERY_MAX_PAGES; i += 1) await calls[i]!.resolve(next(100 * (i + 1)));
    expect(calls).toHaveLength(RECOVERY_MAX_PAGES);
    expect(pages).toHaveLength(RECOVERY_MAX_PAGES);
    expect(outcome).toHaveBeenCalledWith('exceeded');
  });

  it('페이지마다가 아니라 전체 15초가 지나면 진행 중인 조회를 취소하고 exceeded다. 늦은 응답은 버린다', async () => {
    const { calls, pages, outcome } = setup();
    await vi.advanceTimersByTimeAsync(RECOVERY_LIMIT_MS - 1_000);
    await calls[0]!.resolve(next(109));
    await vi.advanceTimersByTimeAsync(1_000);
    expect(calls[1]!.signal.aborted).toBe(true);
    expect(outcome).toHaveBeenCalledWith('exceeded');
    await calls[1]!.resolve(next(null));
    expect(pages).toHaveLength(1);
  });

  it('조회가 실패하면 오류로 끝나고 앞서 받은 페이지는 이미 전달했다', async () => {
    const { calls, pages, outcome } = setup();
    await calls[0]!.resolve(next(109));
    await calls[1]!.reject();
    expect(pages).toHaveLength(1);
    expect(outcome).toHaveBeenCalledWith('error');
  });

  it('취소하면 진행 중인 조회를 취소하고 늦은 응답을 전달하지 않는다', async () => {
    const { calls, pages, abort, outcome } = setup();
    abort.abort();
    expect(calls[0]!.signal.aborted).toBe(true);
    await calls[0]!.resolve(next(109));
    expect(pages).toHaveLength(0);
    expect(calls).toHaveLength(1);
    expect(outcome).toHaveBeenCalledWith('cancelled');
    expect(vi.getTimerCount()).toBe(0);
  });
});
