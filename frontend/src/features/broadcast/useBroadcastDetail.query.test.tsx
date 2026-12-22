import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { act, render } from '@testing-library/react';
import { StrictMode, type ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient, ResponseParser } from '../../shared/api/apiClient';
import type { ApiRequest } from '../../shared/api/requestOptions';
import { ApiError } from '../../shared/api/apiError';
import { createQueryClient } from '../../shared/query/queryClient';
import { broadcastKeys, isDetailNotFound, notFoundDetail, type DetailCache } from './broadcastQueries';
import { DETAIL_POLL_MS, useBroadcastDetail } from './useBroadcastDetail';

// FE-T123: 상세 조회의 Query 공유(RF-D023 (1)·(2), DQ1·DQ4·DQ5).
// 같은 방송을 보는 소비자(상세·스튜디오)는 진행 중 요청과 캐시를 함께 쓰되, 각자의 polling 정책과 정리는 서로 영향을 주지 않는다.

interface Call {
  id: number;
  aborted: boolean;
  respond: (status: string) => void;
  fail: (error: unknown) => void;
}

let calls: Call[];

const body = (id: number, status: string) => ({
  id,
  ownerId: 10,
  ownerNickname: '방송자',
  title: `방송 ${id}`,
  description: null,
  status,
  startedAt: status === 'READY' ? null : '2026-12-21T10:00:00Z',
  interruptedAt: null,
  reconnectDeadlineAt: null,
  endedAt: status === 'ENDED' ? '2026-12-21T10:05:00Z' : null,
  createdAt: '2026-12-21T09:00:00Z',
});

const notFoundError = () => new ApiError({ kind: 'http', status: 404, problem: { code: 'BROADCAST_NOT_FOUND' } as never });

/** 요청마다 응답 시점을 테스트가 정한다. abort되면 공통 Client처럼 canceled로 끝낸다. */
const client = {
  request: (request: ApiRequest, parse?: ResponseParser<unknown>) =>
    new Promise((resolve, reject) => {
      const id = Number(request.path.split('/').pop());
      const call: Call = {
        id,
        aborted: false,
        respond: (status) => resolve(parse ? parse(body(id, status), 200) : body(id, status)),
        fail: reject,
      };
      request.signal?.addEventListener('abort', () => {
        call.aborted = true;
        reject(new ApiError({ kind: 'canceled' }));
      });
      calls.push(call);
    }),
} as unknown as ApiClient;

type Result = ReturnType<typeof useBroadcastDetail>;
interface Consumer {
  name: string;
  id: number;
  keepPolling?: boolean;
}

const latest = new Map<string, Result>();

function Probe({ name, id, keepPolling }: Consumer) {
  latest.set(name, useBroadcastDetail(client, id, keepPolling === undefined ? {} : { keepPolling }));
  return null;
}

function Harness({ consumers, queryClient, strict = false }: { consumers: Consumer[]; queryClient: QueryClient; strict?: boolean }) {
  const tree: ReactNode = (
    <QueryClientProvider client={queryClient}>
      {consumers.map((c) => (
        <Probe key={c.name} {...c} />
      ))}
    </QueryClientProvider>
  );
  return strict ? <StrictMode>{tree}</StrictMode> : tree;
}

function mount(consumers: Consumer[], queryClient = createQueryClient(), strict = false) {
  const view = render(<Harness consumers={consumers} queryClient={queryClient} strict={strict} />);
  return { queryClient, rerender: (next: Consumer[]) => view.rerender(<Harness consumers={next} queryClient={queryClient} strict={strict} />) };
}

const view = (name: string) => latest.get(name)!.view;
const kind = (name: string) => view(name).kind;
const settle = () => act(() => vi.advanceTimersByTimeAsync(0));
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const live = (n: number) => calls.filter((c) => !c.aborted).length - n;

beforeEach(() => {
  calls = [];
  latest.clear();
  vi.useFakeTimers({ shouldAdvanceTime: true });
  vi.setSystemTime(new Date('2026-12-21T10:06:00Z'));
});

afterEach(() => {
  vi.useRealTimers();
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
});

describe('요청 공유와 정리 (FE-T123)', () => {
  it('같은 방송의 두 소비자가 동시에 첫 조회하면 요청은 1건이고 둘 다 그 응답을 쓴다', async () => {
    mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();

    expect(calls).toHaveLength(1);
    act(() => calls[0]!.respond('LIVE'));
    await settle();

    expect(kind('detail')).toBe('loaded');
    expect(kind('studio')).toBe('loaded');
    expect(calls).toHaveLength(1);
  });

  it('한 소비자가 화면을 떠나도 다른 소비자의 진행 중 요청은 취소되지 않고 반영된다', async () => {
    const { rerender } = mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();

    rerender([{ name: 'studio', id: 1, keepPolling: true }]);
    await settle();
    expect(calls[0]!.aborted).toBe(false);

    act(() => calls[0]!.respond('LIVE'));
    await settle();
    expect(kind('studio')).toBe('loaded');
  });

  it('마지막 소비자가 화면을 떠나면 진행 중 요청을 취소하고 늦은 응답은 캐시에 남지 않는다', async () => {
    const { rerender, queryClient } = mount([{ name: 'detail', id: 1 }]);
    await settle();

    rerender([]);
    await settle();

    expect(calls[0]!.aborted).toBe(true);
    expect(queryClient.getQueryData(broadcastKeys.detail(1))).toBeUndefined();
  });

  it('StrictMode 재마운트: 취소된 요청은 반영하지 않고, 정상 완료된 요청 1건만 화면에 반영한다', async () => {
    mount([{ name: 'detail', id: 1 }], createQueryClient(), true);
    await settle();

    const completed = calls.filter((c) => !c.aborted);
    expect(completed).toHaveLength(1);
    act(() => completed[0]!.respond('LIVE'));
    await settle();

    expect(kind('detail')).toBe('loaded');
    expect(live(0)).toBe(1);
  });

  it('방송 ID가 바뀌면 이전 방송의 늦은 응답은 새 방송 화면에 반영되지 않는다', async () => {
    const { rerender } = mount([{ name: 'detail', id: 1 }]);
    await settle();

    rerender([{ name: 'detail', id: 2 }]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();

    expect(kind('detail')).toBe('loading');
    act(() => calls.find((c) => c.id === 2)!.respond('READY'));
    await settle();
    const shown = view('detail');
    expect(shown.kind === 'loaded' && shown.broadcast.id).toBe(2);
  });
});

describe('다시 들어올 때 캐시 (FE-T123, DQ1)', () => {
  it('이전 방문의 캐시를 보이지 않고 loading부터 시작하며, 첫 조회가 실패하면 캐시를 정상 응답으로 쓰지 않는다', async () => {
    const queryClient = createQueryClient();
    queryClient.setQueryData(broadcastKeys.detail(1), { ...body(1, 'LIVE'), startedAt: '2026-12-21T10:00:00Z' });

    mount([{ name: 'detail', id: 1 }], queryClient);
    expect(kind('detail')).toBe('loading');
    await settle();
    act(() => calls[0]!.fail(new ApiError({ kind: 'network' })));
    await settle();

    expect(kind('detail')).toBe('error');
  });

  it('이전 방문에 남은 방송 부재 표시는 다시 들어온 첫 조회를 막지 않는다', async () => {
    const queryClient = createQueryClient();
    queryClient.setQueryData(broadcastKeys.detail(1), notFoundDetail());

    mount([{ name: 'detail', id: 1 }], queryClient);
    await settle();

    expect(calls).toHaveLength(1);
    act(() => calls[0]!.respond('LIVE'));
    await settle();
    expect(kind('detail')).toBe('loaded');
  });
});

describe('방송 부재 전파 (FE-T123, DQ5)', () => {
  it('삭제 확정: 다음 polling을 기다리던 다른 소비자도 부재를 알고 더 조회하지 않는다', async () => {
    mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();

    act(() => latest.get('detail')!.confirmDeleted());
    await settle();
    await advance(DETAIL_POLL_MS * 3);

    expect(kind('detail')).toBe('notFound');
    expect(kind('studio')).toBe('notFound');
    expect(calls).toHaveLength(1);
  });

  it('삭제 확정: 진행 중 요청이 있던 다른 소비자도 부재를 알고, 취소로 이전 상태가 복원돼도 방송이 다시 보이지 않는다', async () => {
    const { queryClient } = mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();
    await advance(DETAIL_POLL_MS); // 다음 조회가 진행 중
    expect(calls).toHaveLength(2);

    act(() => latest.get('detail')!.confirmDeleted());
    await settle();
    await advance(DETAIL_POLL_MS * 3);

    expect(calls[1]!.aborted).toBe(true);
    expect(kind('detail')).toBe('notFound');
    expect(kind('studio')).toBe('notFound');
    expect(calls).toHaveLength(2);
    expect(isDetailNotFound(queryClient.getQueryData<DetailCache>(broadcastKeys.detail(1)))).toBe(true);
  });

  it('상세 조회가 404로 부재를 확정하면 다음 polling을 기다리던 다른 소비자도 요청 없이 멈춘다', async () => {
    const { rerender } = mount([{ name: 'studio', id: 1, keepPolling: true }]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();

    rerender([
      { name: 'studio', id: 1, keepPolling: true },
      { name: 'detail', id: 1 },
    ]);
    await settle();
    act(() => calls[1]!.fail(notFoundError()));
    await settle();
    await advance(DETAIL_POLL_MS * 3);

    expect(kind('detail')).toBe('notFound');
    expect(kind('studio')).toBe('notFound');
    expect(calls).toHaveLength(2);
  });
});

describe('polling 정책 독립 (FE-T123, RF-D023 (1))', () => {
  it('숨김 탭에서 상세는 멈추고 스튜디오만 5초마다 조회한다. 스튜디오의 응답이 상세의 멈춤을 풀지 않는다', async () => {
    mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();

    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });
    act(() => document.dispatchEvent(new Event('visibilitychange')));
    await advance(DETAIL_POLL_MS);
    expect(calls).toHaveLength(2);
    act(() => calls[1]!.respond('LIVE'));
    await advance(DETAIL_POLL_MS);

    expect(calls).toHaveLength(3); // 스튜디오 몫만. 상세는 숨김이라 보내지 않는다
  });

  it('상세의 조회가 실패해 멈춰도 스튜디오는 계속 조회한다', async () => {
    mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();
    await advance(DETAIL_POLL_MS);
    act(() => calls[1]!.fail(new ApiError({ kind: 'network' })));
    await settle();

    const shown = view('detail');
    expect(shown.kind === 'loaded' && shown.stale).toBe(true);
    await advance(DETAIL_POLL_MS);
    expect(calls).toHaveLength(3);
    act(() => calls[2]!.respond('LIVE'));
    await advance(DETAIL_POLL_MS);
    expect(calls).toHaveLength(4); // 스튜디오만 계속
  });

  it('숨김 중 접수한 상태 확인은 다른 소비자가 받은 ENDED로 끝나고, 탭 복귀 때 조회하지 않는다', async () => {
    mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();

    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });
    act(() => document.dispatchEvent(new Event('visibilitychange')));
    act(() => latest.get('detail')!.checkStatus());
    expect(latest.get('detail')!.checking).toBe(true);
    await advance(DETAIL_POLL_MS);
    expect(calls).toHaveLength(2); // 숨김 중 스튜디오 몫
    act(() => calls[1]!.respond('ENDED'));
    await settle();
    expect(latest.get('detail')!.checking).toBe(false);

    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
    act(() => document.dispatchEvent(new Event('visibilitychange')));
    await settle();
    expect(calls).toHaveLength(2);
  });

  it('탭 복귀 조회는 숨김 중 다른 소비자가 시작한 진행 중 요청으로 대신하지 않고 새로 보내며, 그 소비자도 새 응답을 받는다', async () => {
    mount([
      { name: 'detail', id: 1 },
      { name: 'studio', id: 1, keepPolling: true },
    ]);
    await settle();
    act(() => calls[0]!.respond('LIVE'));
    await settle();

    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' });
    act(() => document.dispatchEvent(new Event('visibilitychange')));
    await advance(DETAIL_POLL_MS);
    expect(calls).toHaveLength(2); // 숨김 중 스튜디오가 시작한 요청(진행 중)

    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
    act(() => document.dispatchEvent(new Event('visibilitychange')));
    await settle();

    expect(calls).toHaveLength(3);
    expect(calls[1]!.aborted).toBe(true);
    act(() => calls[2]!.respond('ENDED'));
    await settle();
    const detail = view('detail');
    const studio = view('studio');
    expect(detail.kind === 'loaded' && detail.broadcast.status).toBe('ENDED');
    expect(studio.kind === 'loaded' && studio.broadcast.status).toBe('ENDED');
  });
});
