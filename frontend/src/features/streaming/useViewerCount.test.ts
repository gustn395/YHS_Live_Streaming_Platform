import { act, renderHook } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { server } from '../../test/msw/server';
import type { BroadcastStatus } from '../broadcast/broadcastApi';
import { useViewerCount, VIEWER_POLL_MS } from './useViewerCount';

// FE-T102 (2)·(3): 시청자 수 조회(FE-D134)와 실패·검증(FE-D135). Backend 응답은 MSW, 시간은 가짜 타이머로 움직인다.

const VIEWERS = '*/api/v1/broadcasts/:id/viewers';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const client = createApiClient();

/** 요청마다 방송 ID와 signal(요청 순서대로). */
let calls: { id: string; signal: AbortSignal }[] = [];
let active = 0;
let maxActive = 0;

/** 시청자 수 요청을 기록하고 resolver의 응답을 돌려준다. n은 1부터 센 요청 순서다. */
function onViewers(resolver: (n: number, id: string) => Response | Promise<Response>) {
  server.use(
    http.get(VIEWERS, async ({ params, request }) => {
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

const count = (id: string, viewerCount: number | null) => HttpResponse.json({ broadcastId: Number(id), viewerCount });
const notFound = () => HttpResponse.json({ status: 404, code: 'BROADCAST_NOT_FOUND' }, { status: 404, headers: PROBLEM });
const serverError = () => HttpResponse.json({ status: 500, code: 'COMMON_INTERNAL_ERROR' }, { status: 500, headers: PROBLEM });

function deferred() {
  let resolve!: (response: Response) => void;
  const promise = new Promise<Response>((r) => (resolve = r));
  return { promise, resolve };
}

/** 가짜 시계를 ms만큼 움직이고 그 사이 응답·렌더를 반영한다. */
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
/** 진행 중인 응답을 받아 반영한다. MSW 응답은 여러 마이크로태스크·매크로태스크를 거친다. */
const settle = async () => {
  for (let i = 0; i < 5; i += 1) await advance(0);
};

function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state });
  act(() => {
    document.dispatchEvent(new Event('visibilitychange'));
  });
}

function renderCount(status: BroadcastStatus, id = 10) {
  return renderHook((props: { id: number; status: BroadcastStatus }) => useViewerCount(client, props.id, props.status), {
    initialProps: { id, status },
  });
}

beforeEach(() => {
  calls = [];
  active = 0;
  maxActive = 0;
  // 5초 경계(4,999ms·1ms)를 단언하므로 실제 시간이 가짜 시계에 섞이지 않게 한다(shouldAdvanceTime이면 부하 때 타이머가 앞당겨진다)
  vi.useFakeTimers();
});

afterEach(() => {
  vi.useRealTimers();
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
});

describe('조회 시점(FE-D134)', () => {
  it('LIVE면 바로 조회하고, 응답 전에는 숫자 없이 기다린다', async () => {
    const reply = deferred();
    onViewers(() => reply.promise);
    const { result } = renderCount('LIVE');
    await settle();
    expect(calls).toHaveLength(1);
    expect(result.current).toEqual({ kind: 'loading' });
    reply.resolve(count('10', 3));
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 3 });
  });

  it('INTERRUPTED로 들어와도 바로 조회한다', async () => {
    onViewers((_, id) => count(id, 1));
    const { result } = renderCount('INTERRUPTED');
    await settle();
    expect(calls).toHaveLength(1);
    expect(result.current).toEqual({ kind: 'count', count: 1 });
  });

  it('정상 집계 0은 0으로 둔다', async () => {
    onViewers((_, id) => count(id, 0));
    const { result } = renderCount('LIVE');
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 0 });
  });

  it('앞 요청이 끝난 뒤 5초마다 조회하고 요청이 겹치지 않는다', async () => {
    const slow = deferred();
    onViewers((n, id) => (n === 1 ? slow.promise : count(id, n)));
    renderCount('LIVE');
    await advance(VIEWER_POLL_MS * 2);
    expect(calls).toHaveLength(1);
    slow.resolve(count('10', 1));
    await settle();
    await advance(VIEWER_POLL_MS - 1);
    expect(calls).toHaveLength(1);
    await advance(1);
    await settle();
    expect(calls).toHaveLength(2);
    await advance(VIEWER_POLL_MS);
    await settle();
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it('LIVE↔INTERRUPTED 전이만으로는 다시 조회하거나 타이머를 다시 맞추지 않는다', async () => {
    onViewers((n, id) => count(id, n));
    const { rerender } = renderCount('LIVE');
    await settle();
    await advance(3_000);
    rerender({ id: 10, status: 'INTERRUPTED' });
    rerender({ id: 10, status: 'LIVE' });
    await settle();
    expect(calls).toHaveLength(1);
    await advance(VIEWER_POLL_MS - 3_000);
    await settle();
    expect(calls).toHaveLength(2);
  });

  it.each<BroadcastStatus>(['READY', 'ENDED'])('%s면 요청하지 않고 숨긴다', async (status) => {
    onViewers((_, id) => count(id, 1));
    const { result } = renderCount(status);
    await advance(VIEWER_POLL_MS * 2);
    expect(calls).toHaveLength(0);
    expect(result.current).toEqual({ kind: 'hidden' });
  });

  it('READY에서 LIVE가 되면 바로 조회한다', async () => {
    onViewers((_, id) => count(id, 2));
    const { result, rerender } = renderCount('READY');
    rerender({ id: 10, status: 'LIVE' });
    await settle();
    expect(calls).toHaveLength(1);
    expect(result.current).toEqual({ kind: 'count', count: 2 });
  });

  it('ENDED가 되면 진행 중 요청을 취소하고 멈추며 숨긴다', async () => {
    const reply = deferred();
    onViewers((n, id) => (n === 2 ? reply.promise : count(id, n)));
    const { result, rerender } = renderCount('LIVE');
    await settle();
    await advance(VIEWER_POLL_MS);
    expect(calls).toHaveLength(2);
    rerender({ id: 10, status: 'ENDED' });
    expect(calls[1]?.signal.aborted).toBe(true);
    reply.resolve(count('10', 9));
    await advance(VIEWER_POLL_MS * 2);
    expect(calls).toHaveLength(2);
    expect(result.current).toEqual({ kind: 'hidden' });
  });
});

describe('숨은 탭(FE-D134 (3))', () => {
  it('숨으면 예약을 멈추고, 다시 보이면 바로 1회 조회한다', async () => {
    onViewers((n, id) => count(id, n));
    const { result } = renderCount('LIVE');
    await settle();
    setVisibility('hidden');
    await advance(VIEWER_POLL_MS * 3);
    expect(calls).toHaveLength(1);
    setVisibility('visible');
    await settle();
    expect(calls).toHaveLength(2);
    expect(result.current).toEqual({ kind: 'count', count: 2 });
  });

  it('숨기 전에 보낸 요청은 취소하고 늦은 응답을 반영하지 않으며 타이머를 다시 켜지 않는다', async () => {
    const late = deferred();
    onViewers((n, id) => (n === 2 ? late.promise : count(id, n)));
    const { result } = renderCount('LIVE');
    await settle();
    await advance(VIEWER_POLL_MS);
    expect(calls).toHaveLength(2);
    setVisibility('hidden');
    expect(calls[1]?.signal.aborted).toBe(true);
    late.resolve(count('10', 99));
    await advance(VIEWER_POLL_MS * 3);
    expect(calls).toHaveLength(2);
    expect(result.current).toEqual({ kind: 'count', count: 1 });
  });

  it('숨은 탭에서 처음 열리면 보일 때까지 조회하지 않는다', async () => {
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });
    onViewers((_, id) => count(id, 4));
    const { result } = renderCount('LIVE');
    await advance(VIEWER_POLL_MS);
    expect(calls).toHaveLength(0);
    expect(result.current).toEqual({ kind: 'loading' });
    setVisibility('visible');
    await settle();
    expect(calls).toHaveLength(1);
    expect(result.current).toEqual({ kind: 'count', count: 4 });
  });
});

describe('실패·집계 불가(FE-D135)', () => {
  it('null이면 확인 불가로 두고 다음 주기에 다시 조회한다', async () => {
    onViewers((n, id) => count(id, n === 1 ? null : 5));
    const { result } = renderCount('LIVE');
    await settle();
    expect(result.current).toEqual({ kind: 'unknown' });
    await advance(VIEWER_POLL_MS);
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 5 });
  });

  it.each([
    ['5xx', () => serverError()],
    ['형식 오류', () => HttpResponse.json({ broadcastId: 10, viewerCount: -1 })],
    ['네트워크 오류', () => HttpResponse.error()],
  ])('%s면 마지막 값을 버리고 확인 불가로 두며, 바로 다시 보내지 않고 다음 주기에 조회한다', async (_, fail) => {
    onViewers((n, id) => (n === 2 ? fail() : count(id, n)));
    const { result } = renderCount('LIVE');
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 1 });
    await advance(VIEWER_POLL_MS);
    await settle();
    expect(calls).toHaveLength(2);
    expect(result.current).toEqual({ kind: 'unknown' });
    await advance(VIEWER_POLL_MS - 1);
    expect(calls).toHaveLength(2);
    await advance(1);
    await settle();
    expect(calls).toHaveLength(3);
    expect(result.current).toEqual({ kind: 'count', count: 3 });
  });

  it('404면 숨기고 멈추며, 탭 복귀·전이에도 다시 조회하지 않는다', async () => {
    onViewers(() => notFound());
    const { result, rerender } = renderCount('LIVE');
    await settle();
    expect(result.current).toEqual({ kind: 'hidden' });
    await advance(VIEWER_POLL_MS * 2);
    setVisibility('hidden');
    setVisibility('visible');
    rerender({ id: 10, status: 'INTERRUPTED' });
    rerender({ id: 10, status: 'LIVE' });
    await advance(VIEWER_POLL_MS * 2);
    expect(calls).toHaveLength(1);
    expect(result.current).toEqual({ kind: 'hidden' });
  });

  it('404 뒤 방송이 바뀌면 새로 조회한다', async () => {
    onViewers((_, id) => (id === '10' ? notFound() : count(id, 6)));
    const { result, rerender } = renderCount('LIVE');
    await settle();
    rerender({ id: 11, status: 'LIVE' });
    await settle();
    expect(calls.map((c) => c.id)).toEqual(['10', '11']);
    expect(result.current).toEqual({ kind: 'count', count: 6 });
  });
});

describe('정리(FE-D134 (5))', () => {
  it('화면을 떠나면 요청을 취소하고 더 조회하지 않는다', async () => {
    const reply = deferred();
    onViewers(() => reply.promise);
    const { unmount } = renderCount('LIVE');
    await settle();
    unmount();
    expect(calls[0]?.signal.aborted).toBe(true);
    reply.resolve(count('10', 1));
    await advance(VIEWER_POLL_MS * 2);
    expect(calls).toHaveLength(1);
  });

  it('방송이 바뀌면 이전 요청을 취소하고 그 늦은 응답을 반영하지 않는다', async () => {
    const old = deferred();
    onViewers((n, id) => (n === 1 ? old.promise : count(id, 8)));
    const { result, rerender } = renderCount('LIVE');
    await settle();
    rerender({ id: 11, status: 'LIVE' });
    await settle();
    expect(calls[0]?.signal.aborted).toBe(true);
    old.resolve(count('10', 99));
    await settle();
    expect(result.current).toEqual({ kind: 'count', count: 8 });
  });
});
