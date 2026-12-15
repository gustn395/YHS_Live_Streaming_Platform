import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createChatHarness, historyPage as page } from '../../test/chatHarness';
import { FakeWebSocket } from '../../test/fakeStompSocket';
import { HISTORY_WAIT_MS, useChatLog } from './useChatLog';

// FE-T105·FE-D148~FE-D150: 구독과 기록 조회의 순서·경합·늦은 응답. 실제 연결 Hook과 가짜 WebSocket을 쓰고, 조회 응답 시점은 테스트가 정한다.
let chat: ReturnType<typeof createChatHarness>;
let calls: typeof chat.calls;
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

async function setup() {
  const hook = renderHook(() => useChatLog(chat.client, 7), { wrapper: chat.wrapper });
  await advance(0);
  return hook;
}
const connect = () => chat.connect();
const live = (messageId: number) => chat.live(messageId);
type View = Awaited<ReturnType<typeof setup>>;
const ids = ({ result }: View) => result.current.log.messages.map((m) => m.messageId);

beforeEach(() => {
  chat = createChatHarness();
  calls = chat.calls;
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
  vi.useFakeTimers();
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('첫 조회 (FE-D148)', () => {
  it('연결되기 전에는 조회하지 않고, 연결되면 한 번 조회한다. 3초가 지나도 다시 조회하지 않는다', async () => {
    const hook = await setup();
    expect(calls).toHaveLength(0);
    await connect();
    expect(calls).toHaveLength(1);
    expect(calls[0]).toMatchObject({ path: '/v1/broadcasts/7/chats', before: undefined });
    await advance(HISTORY_WAIT_MS * 2);
    expect(calls).toHaveLength(1);
    expect(hook.result.current.latest).toBe('loading');
    await calls[0]!.resolve(page([2, 1]));
    expect(ids(hook)).toEqual([1, 2]);
    expect(hook.result.current.latest).toBe('idle');
  });

  it('조회 중에 받은 실시간 메시지를 늦은 응답이 지우지 않는다', async () => {
    const hook = await setup();
    await connect();
    await live(3);
    await live(4);
    await calls[0]!.resolve(page([3, 2, 1]));
    expect(ids(hook)).toEqual([1, 2, 3, 4]);
  });

  it('3초 안에 연결되지 않으면 기록부터 조회하고, 뒤늦게 연결되면 한 번만 더 조회한다', async () => {
    const hook = await setup();
    await advance(HISTORY_WAIT_MS - 1);
    expect(calls).toHaveLength(0);
    await advance(1);
    expect(calls).toHaveLength(1);
    await calls[0]!.resolve(page([2, 1]));
    await connect();
    expect(calls).toHaveLength(2);
    await calls[1]!.resolve(page([3, 2, 1]));
    expect(ids(hook)).toEqual([1, 2, 3]);
    await advance(HISTORY_WAIT_MS * 2);
    expect(calls).toHaveLength(2);
  });

  it('타이머 조회 중에 연결되면 그 요청을 취소하고, 취소를 무시한 늦은 응답도 반영하지 않는다', async () => {
    const hook = await setup();
    await advance(HISTORY_WAIT_MS);
    await connect();
    expect(calls).toHaveLength(2);
    expect(calls[0]!.signal.aborted).toBe(true);
    await calls[1]!.resolve(page([9, 8], true));
    await calls[0]!.resolve(page([2, 1]));
    expect(ids(hook)).toEqual([8, 9]);
    expect(hook.result.current.log.cursor).toBe(8);
  });

  it('취소된 요청의 늦은 실패는 조회 실패로 보이지 않는다', async () => {
    const hook = await setup();
    await advance(HISTORY_WAIT_MS);
    await connect();
    await calls[0]!.reject();
    expect(hook.result.current.latest).toBe('loading');
  });

  it('연결이 실패하면 3초를 기다리지 않고 한 번 조회한다', async () => {
    chat.csrf.current = () => Promise.reject(new Error('csrf'));
    const hook = await setup();
    expect(hook.result.current.connection).toEqual({ status: 'ended', cause: 'csrf-unavailable' });
    expect(calls).toHaveLength(1);
    await advance(HISTORY_WAIT_MS * 2);
    expect(calls).toHaveLength(1);
  });

  it('타이머 조회를 시작한 뒤 연결이 끝나면 다시 조회하지 않고, 연결된 뒤 끊겨도 메시지를 유지한다', async () => {
    const before = await setup();
    await advance(HISTORY_WAIT_MS);
    await chat.disconnect();
    expect(calls).toHaveLength(1);
    await calls[0]!.resolve(page([1]));
    expect(ids(before)).toEqual([1]);
    before.unmount();

    calls.length = 0;
    const after = await setup();
    await connect();
    await calls[0]!.resolve(page([1]));
    await live(2);
    await chat.disconnect();
    expect(after.result.current.connection.status).toBe('ended');
    expect(calls).toHaveLength(1);
    expect(ids(after)).toEqual([1, 2]);
  });

  it('늦은 연결 뒤 조회가 실패하면 먼저 받은 기록을 유지하고, 다시 시도가 성공해 이어지지 않으면 그때 내린다', async () => {
    const hook = await setup();
    await advance(HISTORY_WAIT_MS);
    await calls[0]!.resolve(page([2, 1]));
    await connect();
    await calls[1]!.reject();
    expect(hook.result.current.latest).toBe('failed');
    expect(ids(hook)).toEqual([1, 2]);

    act(() => hook.result.current.retryLatest());
    act(() => hook.result.current.retryLatest());
    expect(calls).toHaveLength(3);
    await calls[2]!.resolve(page([60, 50], true));
    expect(ids(hook)).toEqual([50, 60]);
    expect(hook.result.current.log.cursor).toBe(50);
    expect(hook.result.current.latest).toBe('idle');
  });

  it('패널을 떠나면 타이머와 요청을 정리하고 늦은 응답을 무시한다', async () => {
    const waiting = await setup();
    waiting.unmount();
    await advance(HISTORY_WAIT_MS * 2);
    expect(calls).toHaveLength(0);

    const hook = await setup();
    await connect();
    const last = hook.result.current;
    hook.unmount();
    expect(calls[0]!.signal.aborted).toBe(true);
    await calls[0]!.resolve(page([1]));
    expect(hook.result.current).toBe(last);
  });
});

describe('이전 기록 (FE-D149·FE-D150)', () => {
  async function loaded() {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([12, 11], true));
    return hook;
  }

  it('커서로 조회하고, 조회 중에는 다시 눌러도 요청이 하나다', async () => {
    const hook = await loaded();
    act(() => {
      hook.result.current.loadOlder();
      hook.result.current.loadOlder();
    });
    act(() => hook.result.current.loadOlder());
    expect(calls).toHaveLength(2);
    expect(calls[1]!.before).toBe(11);
    expect(hook.result.current.older).toBe('loading');
    await calls[1]!.resolve(page([10, 9]));
    expect(ids(hook)).toEqual([9, 10, 11, 12]);
    expect(hook.result.current.older).toBe('idle');
    // 더 오래된 기록이 없으면 요청하지 않는다
    act(() => hook.result.current.loadOlder());
    expect(calls).toHaveLength(2);
  });

  it('실패하면 메시지와 커서를 유지하고 같은 커서로 다시 조회한다', async () => {
    const hook = await loaded();
    act(() => hook.result.current.loadOlder());
    await calls[1]!.reject();
    expect(hook.result.current.older).toBe('failed');
    expect(ids(hook)).toEqual([11, 12]);
    act(() => hook.result.current.loadOlder());
    expect(calls[2]!.before).toBe(11);
  });

  it('조회 중에 500건 제거로 커서가 바뀌면 그 응답은 버리고 새 커서로 다시 조회할 수 있다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page(Array.from({ length: 502 }, (_, i) => 602 - i), true));
    act(() => hook.result.current.loadOlder());
    act(() => hook.result.current.trim());
    await calls[1]!.resolve(page([100, 99]));
    expect(ids(hook)[0]).toBe(103);
    expect(hook.result.current.older).toBe('idle');
    act(() => hook.result.current.loadOlder());
    expect(calls[2]!.before).toBe(103);
  });

  it('패널을 떠나면 이전 기록 요청도 취소한다', async () => {
    const hook = await loaded();
    act(() => hook.result.current.loadOlder());
    hook.unmount();
    expect(calls[1]!.signal.aborted).toBe(true);
  });
});
