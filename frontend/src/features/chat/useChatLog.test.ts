import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { chatMessage, createChatHarness, donationMessage, historyPage as page, recoveredPage } from '../../test/chatHarness';
import { FakeWebSocket } from '../../test/fakeStompSocket';
import { RECOVERY_LIMIT_MS } from './chatRecovery';
import { HISTORY_WAIT_MS, SPREAD_MS, useChatLog } from './useChatLog';

// FE-T105·FE-D148~FE-D150: 구독과 기록 조회의 순서·경합·늦은 응답. 실제 연결 Hook과 가짜 WebSocket을 쓰고, 조회 응답 시점은 테스트가 정한다.
let chat: ReturnType<typeof createChatHarness>;
let calls: typeof chat.calls;
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

const onStatusSignal = vi.fn();
const onBroadcastDeleted = vi.fn();

async function setup(ended = false) {
  const hook = renderHook((props: { ended: boolean }) => useChatLog(chat.client, 7, { ...props, onStatusSignal, onBroadcastDeleted }), {
    wrapper: chat.wrapper,
    initialProps: { ended },
  });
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
  vi.spyOn(Math, 'random').mockReturnValue(1);
  onStatusSignal.mockClear();
  onBroadcastDeleted.mockClear();
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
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

  it('3초 안에 연결되지 않으면 기록부터 조회하고, 뒤늦게 연결되면 그 기록부터 한 번 복구한다', async () => {
    const hook = await setup();
    await advance(HISTORY_WAIT_MS - 1);
    expect(calls).toHaveLength(0);
    await advance(1);
    expect(calls).toHaveLength(1);
    await calls[0]!.resolve(page([2, 1]));
    await connect();
    expect(calls).toHaveLength(2);
    expect(calls[1]!.after).toBe(0);
    await calls[1]!.resolve(recoveredPage([1, 2, 3]));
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
    expect(hook.result.current.connection).toEqual({ status: 'reconnecting' });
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
    expect(after.result.current.connection.status).toBe('reconnecting');
    expect(calls).toHaveLength(1);
    expect(ids(after)).toEqual([1, 2]);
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

describe('누락 복구 (FE-D167)', () => {
  /** 10~13을 받은 뒤 끊겼다가 다시 연결해 복구를 시작했다. 복구 조회는 calls[1]이다. */
  async function recovering() {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([13, 12, 11, 10], true));
    await chat.disconnect();
    await advance(1_000);
    await connect();
    return hook;
  }

  it('구독이 확인되기 전에는 복구 조회를 시작하지 않는다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([10], true));
    await chat.disconnect();
    await advance(1_000);
    expect(FakeWebSocket.instances).toHaveLength(2);
    expect(calls).toHaveLength(1);
    expect(hook.result.current.synced).toBe(false);
  });

  it('가장 오래된 메시지부터 조회해 새 메시지와 삭제를 맞춘다. 끝나기 전에는 synced가 아니다', async () => {
    const hook = await recovering();
    expect(calls).toHaveLength(2);
    expect(calls[1]).toMatchObject({ after: 9, before: undefined });
    expect(hook.result.current.connection.status).toBe('connected');
    expect(hook.result.current.synced).toBe(false);
    await calls[1]!.resolve(recoveredPage([10, 12, 13, 20]));
    expect(ids(hook)).toEqual([10, 12, 13, 20]);
    expect(hook.result.current.log.cursor).toBe(10);
    expect(hook.result.current.synced).toBe(true);
  });

  // FE-T127
  it('후원 메시지만 있는 복구 페이지를 지나 그 뒤의 TEXT까지 받는다', async () => {
    const hook = await recovering();
    await calls[1]!.resolve({ ...recoveredPage([10, 11, 12, 13], true) });
    expect(calls[2]!.after).toBe(13);
    await calls[2]!.resolve({ items: [donationMessage(14), donationMessage(15)], hasNext: true, nextCursor: 15 });
    expect(calls[3]!.after).toBe(15);
    await calls[3]!.resolve(recoveredPage([16]));
    expect(ids(hook)).toEqual([10, 11, 12, 13, 14, 15, 16]);
    expect(hook.result.current.synced).toBe(true);
  });

  it('첫 기록이 후원 메시지뿐이어도 이전 기록을 이어서 받고, 재연결하면 가장 오래된 후원 메시지부터 복구한다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve({ items: [donationMessage(21), donationMessage(20)], hasNext: true, nextCursor: 20 });
    expect(ids(hook)).toEqual([20, 21]);
    act(() => hook.result.current.loadOlder());
    expect(calls[1]!.before).toBe(20);
    await calls[1]!.resolve({ items: [donationMessage(19)], hasNext: true, nextCursor: 19 });
    await chat.disconnect();
    await advance(1_000);
    await connect();
    expect(calls[2]).toMatchObject({ after: 18, before: undefined });
    await calls[2]!.resolve({ items: [donationMessage(19), donationMessage(20), donationMessage(21), chatMessage(22)], hasNext: false, nextCursor: null });
    expect(ids(hook)).toEqual([19, 20, 21, 22]);
    expect(hook.result.current.log.cursor).toBe(19);
  });

  it('첫 연결의 최신 기록을 기다리는 동안에도 synced가 아니다', async () => {
    const hook = await setup();
    await connect();
    expect(hook.result.current.synced).toBe(false);
    await calls[0]!.resolve(page([1]));
    expect(hook.result.current.synced).toBe(true);
  });

  it('복구 중에 받은 실시간 메시지는 응답에 없어도 남는다', async () => {
    const hook = await recovering();
    await live(30);
    await calls[1]!.resolve(recoveredPage([10, 11, 12, 13]));
    expect(ids(hook)).toEqual([10, 11, 12, 13, 30]);
  });

  it('복구 중에 불러온 이전 기록과 서로의 커서·구간을 바꾸지 않는다', async () => {
    const hook = await recovering();
    act(() => hook.result.current.loadOlder());
    expect(calls[2]!.before).toBe(10);
    await calls[2]!.resolve(page([9, 8], true));
    expect(hook.result.current.log.cursor).toBe(8);
    await calls[1]!.resolve(recoveredPage([10, 11], true));
    expect(calls[3]!.after).toBe(11);
    await calls[3]!.resolve(recoveredPage([12, 13]));
    expect(ids(hook)).toEqual([8, 9, 10, 11, 12, 13]);
    expect(hook.result.current.log.cursor).toBe(8);
  });

  it('구독 확인 전에 시작한 이전 기록 조회는 같은 커서로 다시 시작한다(그 사이 삭제를 놓치지 않는다)', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([11, 10], true));
    await chat.disconnect();
    act(() => hook.result.current.loadOlder());
    await advance(1_000);
    await connect();
    expect(calls[1]!.signal.aborted).toBe(true);
    const restarted = calls.filter((c) => c.before === 10)[1]!;
    await calls[1]!.resolve(page([9, 8]));
    expect(ids(hook)).toEqual([10, 11]);
    await restarted.resolve(page([8]));
    expect(ids(hook)).toEqual([8, 10, 11]);
    expect(hook.result.current.older).toBe('idle');
  });

  it('실패하면 확인한 구간까지만 반영하고 연결을 유지한다. 다시 시도하면 처음부터 다시 복구한다', async () => {
    const hook = await recovering();
    await calls[1]!.resolve(recoveredPage([11], true));
    await calls[2]!.reject();
    expect(ids(hook)).toEqual([11, 12, 13]);
    expect(hook.result.current.latest).toBe('failed');
    expect(hook.result.current.synced).toBe(true);
    expect(hook.result.current.connection.status).toBe('connected');

    act(() => hook.result.current.retryLatest());
    act(() => hook.result.current.retryLatest());
    expect(calls).toHaveLength(4);
    expect(calls[3]!.after).toBe(10);
    expect(hook.result.current.synced).toBe(false);
    await calls[3]!.resolve(recoveredPage([11, 12]));
    expect(ids(hook)).toEqual([11, 12]);
    expect(hook.result.current.latest).toBe('idle');
  });

  it('15초를 넘기면 최신 30건으로 다시 구성한다. 현재 연결의 실시간 메시지와 전송 기준은 지킨다', async () => {
    const hook = await recovering();
    await live(500);
    await advance(RECOVERY_LIMIT_MS);
    expect(calls[1]!.signal.aborted).toBe(true);
    expect(calls[2]).toMatchObject({ before: undefined, after: undefined });
    expect(hook.result.current.synced).toBe(false);
    await calls[1]!.resolve(recoveredPage([10, 11]));
    await calls[2]!.resolve(page([490, 480], true));
    expect(ids(hook)).toEqual([480, 490, 500]);
    expect(hook.result.current.log).toMatchObject({ cursor: 480, maxSeen: 500 });
    expect(hook.result.current.synced).toBe(true);
  });

  it('재구성할 때 이전 연결에서 실시간으로 받은 메시지는 남기지 않는다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([2, 1]));
    await live(3);
    await chat.disconnect();
    await advance(1_000);
    await connect();
    await live(50);
    await advance(RECOVERY_LIMIT_MS);
    await calls.at(-1)!.resolve(page([41, 40], true));
    expect(ids(hook)).toEqual([40, 41, 50]);
  });

  it('복구 중에 부른 이전 기록이 재구성 뒤에 오면 버린다', async () => {
    const hook = await recovering();
    act(() => hook.result.current.loadOlder());
    await advance(RECOVERY_LIMIT_MS);
    await calls[3]!.resolve(page([490, 480], true));
    await calls[2]!.resolve(page([9, 8]));
    expect(ids(hook)).toEqual([480, 490]);
    expect(hook.result.current.log.cursor).toBe(480);
  });

  it('재구성 조회도 실패하면 메시지를 유지하고 다시 시도를 보인다', async () => {
    const hook = await recovering();
    await advance(RECOVERY_LIMIT_MS);
    await calls[2]!.reject();
    expect(ids(hook)).toEqual([10, 11, 12, 13]);
    expect(hook.result.current.latest).toBe('failed');
    expect(hook.result.current.synced).toBe(true);
  });

  it('복구 중에 끊기면 그 복구를 취소하고, 다음 연결에서 처음부터 다시 한다', async () => {
    const hook = await recovering();
    await chat.disconnect();
    expect(calls[1]!.signal.aborted).toBe(true);
    await calls[1]!.resolve(recoveredPage([10]));
    expect(ids(hook)).toEqual([10, 11, 12, 13]);
    await advance(2_000);
    await connect();
    expect(calls[2]!.after).toBe(9);
    await calls[2]!.resolve(recoveredPage([10, 11, 12, 13]));
    expect(hook.result.current.synced).toBe(true);
  });

  it('복구 중에 인증이 바뀌면 그 복구의 응답을 반영하지 않는다', async () => {
    const hook = await recovering();
    chat.auth.state = { status: 'unauthenticated', epoch: 5, reason: 'initial' };
    hook.rerender({ ended: false });
    await advance(0);
    expect(calls[1]!.signal.aborted).toBe(true);
    await calls[1]!.resolve(recoveredPage([10]));
    expect(ids(hook)).toEqual([10, 11, 12, 13]);
  });

  it('첫 기록을 받기 전에 끊기면 연결을 기다리지 않고 기록을 조회한다', async () => {
    const hook = await setup();
    await connect();
    await chat.disconnect();
    expect(calls).toHaveLength(2);
    await calls[1]!.resolve(page([2, 1]));
    expect(ids(hook)).toEqual([1, 2]);
    expect(hook.result.current.latest).toBe('idle');
  });
});

describe('방송 상태 알림 (FE-D162)', () => {
  it('연속 알림은 1초 안에 한 번의 재조회 신호로 합친다', async () => {
    await setup();
    await connect();
    await chat.status('INTERRUPTED');
    await chat.status('LIVE');
    expect(onStatusSignal).not.toHaveBeenCalled();
    await advance(SPREAD_MS);
    expect(onStatusSignal).toHaveBeenCalledTimes(1);
    await chat.status('ENDED');
    await advance(SPREAD_MS);
    expect(onStatusSignal).toHaveBeenCalledTimes(2);
  });

  it('권한 거부로 멈추면 방송 상태를 한 번 확인하게 한다', async () => {
    const hook = await setup();
    await connect();
    await chat.stompError('AUTH_ACCESS_DENIED');
    await advance(60_000);
    expect(hook.result.current.connection.status).toBe('stopped');
    expect(onStatusSignal).toHaveBeenCalledTimes(1);
  });

  it('방송 삭제는 기다리지 않고 바로 알린다', async () => {
    await setup();
    await connect();
    await chat.broadcastDeleted();
    expect(onBroadcastDeleted).toHaveBeenCalledTimes(1);
  });

  it('화면을 떠나면 예약한 신호를 보내지 않는다', async () => {
    const hook = await setup();
    await connect();
    await chat.status('ENDED');
    hook.unmount();
    await advance(SPREAD_MS);
    expect(onStatusSignal).not.toHaveBeenCalled();
  });
});

describe('종료된 방송 (FE-D163)', () => {
  it('처음부터 ENDED면 연결하지 않고 기록을 바로 한 번 조회한다', async () => {
    const hook = await setup(true);
    expect(FakeWebSocket.instances).toHaveLength(0);
    expect(calls).toHaveLength(1);
    await calls[0]!.resolve(page([2, 1]));
    await advance(60_000);
    expect(ids(hook)).toEqual([1, 2]);
    expect(calls).toHaveLength(1);
  });

  it('ENDED로 바뀌면 진행 중인 복구를 취소하고 1초 안에 최신 기록을 한 번 조회해 합친다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([11, 10], true));
    await chat.disconnect();
    await advance(1_000);
    await connect();
    hook.rerender({ ended: true });
    expect(calls[1]!.signal.aborted).toBe(true);
    expect(calls).toHaveLength(2);
    await advance(SPREAD_MS);
    expect(calls).toHaveLength(3);
    await calls[2]!.resolve(page([12, 11, 10], true));
    await advance(60_000);
    expect(ids(hook)).toEqual([10, 11, 12]);
    expect(calls).toHaveLength(3);
    expect(hook.result.current.connection.status).toBe('closed');
  });

  it('끊긴 적 없이 실시간으로 많이 받은 뒤 ENDED가 돼도 보던 기록을 내리지 않는다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([11, 10], true));
    for (let id = 12; id <= 60; id += 1) await live(id);
    hook.rerender({ ended: true });
    await advance(SPREAD_MS);
    await calls[1]!.resolve(page([60, 59, 58], true));
    expect(ids(hook)).toEqual(Array.from({ length: 51 }, (_, i) => 10 + i));
    // 실시간으로만 받은 구간은 빠짐없다고 볼 수 없으므로 이전 기록은 새 페이지부터 이어 받는다(FE-D224)
    expect(hook.result.current.log.cursor).toBe(58);
  });

  it('기록을 끝까지 받은 화면에서 놓친 TEXT도 종료 뒤 이전 기록으로 받는다. 후원 메시지만 있는 페이지도 지나간다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([2, 1]));
    expect(hook.result.current.log.cursor).toBeNull();
    // 3(TEXT)과 4·5(DONATION)의 실시간 전달이 빠졌다
    await live(6);
    hook.rerender({ ended: true });
    await advance(SPREAD_MS);
    await calls[1]!.resolve(page([7, 6], true));
    expect(ids(hook)).toEqual([1, 2, 6, 7]);
    act(() => hook.result.current.loadOlder());
    expect(calls[2]!.before).toBe(6);
    await calls[2]!.resolve({ items: [donationMessage(5), donationMessage(4)], hasNext: true, nextCursor: 4 });
    expect(ids(hook)).toEqual([1, 2, 4, 5, 6, 7]);
    act(() => hook.result.current.loadOlder());
    expect(calls[3]!.before).toBe(4);
    await calls[3]!.resolve(page([3, 2, 1]));
    expect(ids(hook)).toEqual([1, 2, 3, 4, 5, 6, 7]);
    expect(hook.result.current.log.cursor).toBeNull();
  });

  it('복구하지 못한 연결이 ENDED가 되면 이어짐을 보장할 수 없으므로 먼저 받은 기록을 내린다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([11, 10], true));
    await chat.disconnect();
    await advance(1_000);
    await connect();
    await calls[1]!.reject();
    await live(60);
    hook.rerender({ ended: true });
    await advance(SPREAD_MS);
    await calls[2]!.resolve(page([60, 59, 58], true));
    expect(ids(hook)).toEqual([58, 59, 60]);
    expect(hook.result.current.log.cursor).toBe(58);
  });

  it('복구를 마친 연결 뒤 다음 연결의 복구가 실패한 채 끝나도, 이전 연결이 받은 위치에 닿으면 기록을 두고 새 페이지부터 이어 받는다', async () => {
    const hook = await setup();
    await connect();
    const range = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => from + i);
    await calls[0]!.resolve(page([40, 39], true));
    await live(50); // 41~49의 실시간 전달이 빠졌다
    await chat.disconnect();
    await advance(1_000);
    await connect();
    await calls[1]!.reject();
    hook.rerender({ ended: true });
    await advance(SPREAD_MS);
    await calls[2]!.resolve(page(range(45, 52).reverse(), true));
    expect(ids(hook)).toEqual([39, 40, ...range(45, 52)]);
    act(() => hook.result.current.loadOlder());
    expect(calls[3]!.before).toBe(45);
    await calls[3]!.resolve(page(range(38, 44).reverse(), true));
    expect(ids(hook)).toEqual(range(38, 52));
  });

  it('마지막 조회를 기다리는 동안 다시 시도를 눌러도 조회는 한 번이다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.reject();
    hook.rerender({ ended: true });
    act(() => hook.result.current.retryLatest());
    await calls[1]!.resolve(page([11, 10]));
    await advance(60_000);
    expect(calls).toHaveLength(2);
    expect(hook.result.current.latest).toBe('idle');
  });

  it('그 조회가 실패하면 메시지를 유지하고 다시 시도할 수 있다', async () => {
    const hook = await setup();
    await connect();
    await calls[0]!.resolve(page([10], true));
    hook.rerender({ ended: true });
    await advance(SPREAD_MS);
    await calls[1]!.reject();
    expect(hook.result.current.latest).toBe('failed');
    expect(ids(hook)).toEqual([10]);
    act(() => hook.result.current.retryLatest());
    await calls[2]!.resolve(page([11, 10], true));
    expect(ids(hook)).toEqual([10, 11]);
  });
});

describe('전송 결과 확인에 알리는 것 (FE-D166)', () => {
  async function listening() {
    const hook = await setup();
    const heard: string[] = [];
    act(() => {
      hook.result.current.channel.listen({
        onMessage: () => {},
        onSendError: () => {},
        onInterrupted: () => heard.push('interrupted'),
        onPage: ({ items }) => heard.push(`page ${items.map((m) => m.messageId).join()}`),
        onChecked: (result) => heard.push(result),
      });
    });
    await connect();
    await calls[0]!.resolve(page([10]));
    heard.length = 0;
    return { hook, heard };
  }

  it('끊기면 알리고, 복구한 페이지와 끝까지 확인했음을 알린다', async () => {
    const { heard } = await listening();
    await chat.disconnect();
    expect(heard).toEqual(['interrupted']);
    await advance(1_000);
    await connect();
    await calls[1]!.resolve({ items: [chatMessage(10), chatMessage(11)], hasNext: false, nextCursor: null });
    expect(heard).toEqual(['interrupted', 'page 10,11', 'checked']);
  });

  it('복구가 실패하거나 재연결이 멈추면 확인하지 못했음을 알린다', async () => {
    const { heard } = await listening();
    await chat.disconnect();
    await advance(1_000);
    await connect();
    await calls[1]!.reject();
    expect(heard).toEqual(['interrupted', 'unchecked']);
    heard.length = 0;
    await chat.stompError('AUTH_ACCESS_DENIED');
    expect(heard).toEqual(['interrupted', 'unchecked']);
  });

  it('ENDED면 마지막 조회를 알리고, 그 조회가 실패해도 따로 조회하게 하지 않는다', async () => {
    const { hook, heard } = await listening();
    hook.rerender({ ended: true });
    await advance(SPREAD_MS);
    await calls[1]!.resolve(page([11, 10]));
    expect(heard).toEqual(['interrupted', 'page 11,10', 'checked']);
  });
});
