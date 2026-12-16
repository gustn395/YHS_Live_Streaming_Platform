import { act, renderHook } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { server } from '../../test/msw/server';
import { CONNECTION_COUNT_POLL_MS, useChatConnectionCount } from './useChatConnectionCount';

// FE-T108: 채팅 접속자 수 조회(FE-D171)와 값을 모를 때(FE-D172). Backend 응답은 MSW, 시간은 가짜 타이머로 움직인다.

const PROBLEM = { 'Content-Type': 'application/problem+json' };
const client = createApiClient();

/** 요청마다 방송 ID와 signal(요청 순서대로). */
let calls: { id: string; signal: AbortSignal }[] = [];
let active = 0;
let maxActive = 0;

/** 요청을 기록하고 resolver의 응답을 돌려준다. n은 1부터 센 요청 순서다. */
function onCount(resolver: (n: number, id: string) => Response | Promise<Response>) {
  server.use(
    http.get('*/api/v1/broadcasts/:id/chats/connections', async ({ params, request }) => {
      calls.push({ id: String(params.id), signal: request.signal });
      active += 1;
      maxActive = Math.max(maxActive, active);
      try {
        return await resolver(calls.length, String(params.id));
      } finally {
        active -= 1;
      }
    }),
  );
}

const count = (connectionCount: unknown, broadcastId = 10) => HttpResponse.json({ broadcastId, connectionCount });
const problem = (status: number, code?: string) => HttpResponse.json({ status, ...(code === undefined ? {} : { code }) }, { status, headers: PROBLEM });
const notFound = () => problem(404, 'BROADCAST_NOT_FOUND');

function deferred() {
  let resolve!: (response: Response) => void;
  const promise = new Promise<Response>((r) => (resolve = r));
  return { promise, resolve };
}

const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
/** 진행 중인 응답을 받아 반영한다. MSW 응답은 여러 태스크를 거친다. */
const settle = async () => {
  for (let i = 0; i < 5; i += 1) await advance(0);
};
/** 다음 주기까지 움직이고 그 응답을 반영한다. */
const nextPoll = async () => {
  await advance(CONNECTION_COUNT_POLL_MS);
  await settle();
};

function setVisible(visible: boolean) {
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue(visible ? 'visible' : 'hidden');
  act(() => void document.dispatchEvent(new Event('visibilitychange')));
}

function setup(initial: { id?: number; ended?: boolean } = {}) {
  return renderHook(({ id, ended }) => useChatConnectionCount(client, id, ended), { initialProps: { id: 10, ended: false, ...initial } });
}

beforeEach(() => {
  calls = [];
  active = 0;
  maxActive = 0;
  // 10초 경계를 단언하므로 실제 시간을 섞지 않는다
  vi.useFakeTimers();
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('조회 시점 (FE-D171)', () => {
  it('바로 조회하고, 응답 전에는 숫자 없이 기다린다', async () => {
    const reply = deferred();
    onCount(() => reply.promise);
    const { result } = setup();
    await settle();
    expect(calls.map(({ id }) => id)).toEqual(['10']);
    expect(result.current).toEqual({ kind: 'loading' });
    reply.resolve(count(3));
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 3 });
  });

  it('정상 집계 0은 0이다', async () => {
    onCount(() => count(0));
    const { result } = setup();
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 0 });
  });

  it('응답이 끝난 뒤 10초를 세고, 응답이 늦어도 요청은 하나다', async () => {
    const slow = deferred();
    onCount((n) => (n === 1 ? slow.promise : count(n)));
    const { result } = setup();
    // 공통 Client의 요청 시간 제한보다 짧게 늦춘다
    await advance(9_000);
    expect(calls).toHaveLength(1);
    slow.resolve(count(1));
    await settle();
    await advance(CONNECTION_COUNT_POLL_MS - 1);
    expect(calls).toHaveLength(1);
    await advance(1);
    await settle();
    expect(calls).toHaveLength(2);
    expect(result.current).toEqual({ kind: 'count', count: 2 });
    expect(maxActive).toBe(1);
  });
});

describe('숨은 탭 (FE-D171 (3))', () => {
  it('숨으면 예약을 지우고, 다시 보이면 바로 한 번 조회한 뒤 10초를 센다', async () => {
    onCount((n) => count(n));
    const { result } = setup();
    await settle();
    setVisible(false);
    await advance(60_000);
    expect(calls).toHaveLength(1);
    expect(result.current).toEqual({ kind: 'count', count: 1 });

    setVisible(true);
    await settle();
    expect(calls).toHaveLength(2);
    await advance(CONNECTION_COUNT_POLL_MS - 1);
    expect(calls).toHaveLength(2);
    await advance(1);
    await settle();
    expect(calls).toHaveLength(3);
  });

  it('숨을 때 진행 중이던 요청은 끝까지 두고 값을 반영하지만, 다음 조회는 예약하지 않는다', async () => {
    const reply = deferred();
    onCount((n) => (n === 1 ? reply.promise : count(n)));
    const { result } = setup();
    await settle();
    setVisible(false);
    expect(calls[0]!.signal.aborted).toBe(false);
    reply.resolve(count(5));
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 5 });
    await advance(60_000);
    expect(calls).toHaveLength(1);
    setVisible(true);
    await settle();
    expect(calls).toHaveLength(2);
  });

  it('요청이 진행 중일 때 돌아오면 추가로 요청하지 않고, 그 요청이 끝난 뒤 10초를 센다', async () => {
    const reply = deferred();
    onCount((n) => (n === 1 ? reply.promise : count(n)));
    setup();
    await settle();
    setVisible(false);
    setVisible(true);
    await advance(3_000);
    expect(calls).toHaveLength(1);
    reply.resolve(count(5));
    await settle();
    await advance(CONNECTION_COUNT_POLL_MS - 1);
    expect(calls).toHaveLength(1);
    await advance(1);
    await settle();
    expect(calls).toHaveLength(2);
    expect(maxActive).toBe(1);
  });

  it('보이는 채로 이벤트가 겹쳐 와도 예약보다 앞당겨 조회하지 않는다', async () => {
    onCount((n) => count(n));
    setup();
    await settle();
    setVisible(true);
    setVisible(true);
    await settle();
    expect(calls).toHaveLength(1);
  });

  it('숨은 채로 열리면 보일 때 처음 조회한다', async () => {
    onCount(() => count(1));
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    const { result } = setup();
    await advance(60_000);
    expect(calls).toHaveLength(0);
    expect(result.current).toEqual({ kind: 'loading' });
    setVisible(true);
    await settle();
    expect(calls).toHaveLength(1);
  });
});

describe('값을 모를 때 (FE-D172)', () => {
  const failures: [string, () => Response][] = [
    ['집계 불가(null)', () => count(null)],
    ['서버 오류', () => problem(500, 'COMMON_INTERNAL_ERROR')],
    ['네트워크 오류', () => HttpResponse.error()],
    ['형식 오류(음수)', () => count(-1)],
    ['형식 오류(다른 방송)', () => count(3, 11)],
    ['code 없는 404', () => problem(404)],
  ];

  it.each(failures)('%s면 마지막 정상 값을 유지하고 다음 주기에 다시 조회한다', async (_, reply) => {
    onCount((n) => (n === 2 ? reply() : count(n)));
    const { result } = setup();
    await settle();
    await nextPoll();
    expect(calls).toHaveLength(2);
    expect(result.current).toEqual({ kind: 'count', count: 1 });
    await advance(CONNECTION_COUNT_POLL_MS - 1);
    expect(calls).toHaveLength(2);
    await advance(1);
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 3 });
  });

  it.each(failures)('정상 조회 이력이 없을 때 %s면 확인 불가이고, 다음 주기에 회복한다', async (_, reply) => {
    onCount((n) => (n === 1 ? reply() : count(n)));
    const { result } = setup();
    await settle();
    expect(result.current).toEqual({ kind: 'unknown' });
    await nextPoll();
    expect(result.current).toEqual({ kind: 'count', count: 2 });
  });

  it('방송 없음 404면 숨기고, 시간이 지나거나 탭이 돌아와도 다시 조회하지 않는다', async () => {
    onCount((n) => (n === 1 ? count(1) : notFound()));
    const { result } = setup();
    await settle();
    await nextPoll();
    expect(result.current).toEqual({ kind: 'hidden' });
    await advance(60_000);
    setVisible(false);
    setVisible(true);
    await settle();
    expect(calls).toHaveLength(2);
  });
});

describe('정리 (FE-D171 (4), FE-D172 (2)·(3))', () => {
  it('처음부터 ENDED면 조회하지 않고 숨긴다', async () => {
    onCount(() => count(1));
    const { result } = setup({ ended: true });
    await advance(60_000);
    expect(calls).toHaveLength(0);
    expect(result.current).toEqual({ kind: 'hidden' });
  });

  it('ENDED가 되면 진행 중인 요청을 취소하고 다시 조회하지 않는다', async () => {
    const reply = deferred();
    onCount((n) => (n === 1 ? count(1) : reply.promise));
    const { result, rerender } = setup();
    await settle();
    await nextPoll();
    rerender({ id: 10, ended: true });
    await settle();
    expect(calls[1]!.signal.aborted).toBe(true);
    expect(result.current).toEqual({ kind: 'hidden' });
    reply.resolve(count(9));
    await settle();
    setVisible(false);
    setVisible(true);
    await advance(60_000);
    expect(calls).toHaveLength(2);
    expect(result.current).toEqual({ kind: 'hidden' });
  });

  it('방송이 바뀌면 이전 값과 늦은 응답을 쓰지 않고 새 방송을 조회한다', async () => {
    const old = deferred();
    const fresh = deferred();
    onCount((n) => (n === 1 ? count(1) : n === 2 ? old.promise : fresh.promise));
    const { result, rerender } = setup();
    await settle();
    await nextPoll();
    rerender({ id: 11, ended: false });
    await settle();
    expect(calls.map(({ id }) => id)).toEqual(['10', '10', '11']);
    expect(calls[1]!.signal.aborted).toBe(true);
    expect(result.current).toEqual({ kind: 'loading' });
    old.resolve(count(9));
    await settle();
    expect(result.current).toEqual({ kind: 'loading' });
    fresh.resolve(problem(500));
    await settle();
    expect(result.current).toEqual({ kind: 'unknown' });
  });

  it('404로 멈춘 뒤 방송이 바뀌면 새 방송은 조회한다', async () => {
    onCount((_, id) => (id === '10' ? notFound() : count(4, 11)));
    const { result, rerender } = setup();
    await settle();
    rerender({ id: 11, ended: false });
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 4 });
  });

  it('화면을 떠나면 요청을 취소하고 타이머를 남기지 않는다', async () => {
    const reply = deferred();
    onCount((n) => (n === 1 ? count(1) : reply.promise));
    const waiting = setup();
    await settle();
    // 공통 Client·MSW의 타이머가 섞일 수 있어 예약한 다음 조회가 해제됐는지만 본다
    const before = vi.getTimerCount();
    waiting.unmount();
    expect(vi.getTimerCount()).toBe(before - 1);
    const pending = setup();
    await settle();
    pending.unmount();
    expect(calls[1]!.signal.aborted).toBe(true);
    reply.resolve(count(2));
    await settle();
    setVisible(false);
    setVisible(true);
    await advance(60_000);
    expect(calls).toHaveLength(2);
  });
});
