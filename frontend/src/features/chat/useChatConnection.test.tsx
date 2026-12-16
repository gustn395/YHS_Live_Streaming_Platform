import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { FakeWebSocket, stompFrame } from '../../test/fakeStompSocket';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import type { AuthState } from '../auth/authState';
import { MemberProfileContext, type MemberProfileContextValue } from '../profile/memberProfileContext';
import type { ChatSendError } from './chatSend';
import type { ChatTopicEvent } from './chatTopic';
import { useChatConnection } from './useChatConnection';

// FE-T104·FE-D142: 방송 화면이 연결 하나를 소유한다. FE-T107: 다시 연결(FE-D164), 인증(FE-D165), 종료된 방송(FE-D163).
// 간격·횟수·보류의 세부는 chatReconnect.test.ts가 확인한다.
const CONNECTED = stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' });
const anonymous: AuthState<unknown> = { status: 'unauthenticated', epoch: 0, reason: 'initial' };
const member: AuthState<unknown> = { status: 'authenticated', epoch: 1, principal: { memberId: 3, role: 'USER' } };

interface World {
  broadcastId: number;
  auth: AuthState<unknown>;
  ended: boolean;
  profile: MemberProfileContextValue['status'];
}

const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const count = () => FakeWebSocket.instances.length;
const last = () => FakeWebSocket.instances.at(-1)!;
const open = () => FakeWebSocket.instances.filter((ws) => ws.readyState === FakeWebSocket.OPEN);
const queueSubscribed = (ws: FakeWebSocket) => ws.sent.some((frame) => frame.includes('destination:/user/queue/errors'));

function connect(ws = last()) {
  act(() => {
    ws.open();
    ws.receive(CONNECTED);
    ws.confirmSubscription();
  });
}
const drop = (ws = last()) => act(() => ws.serverClose(1006));
const refuse = (code: string, ws = last()) => act(() => ws.receive(stompFrame('ERROR', { message: code })));

function setVisible(visible: boolean) {
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue(visible ? 'visible' : 'hidden');
  act(() => void document.dispatchEvent(new Event('visibilitychange')));
}
function setOnline(online: boolean) {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(online);
  act(() => void window.dispatchEvent(new Event(online ? 'online' : 'offline')));
}

async function setup(initial: Partial<World> = {}) {
  const world: World = { broadcastId: 10, auth: anonymous, ended: false, profile: 'loading', ...initial };
  const obtainCsrfToken = vi.fn(() => Promise.resolve('csrf-token'));
  const client = { request: vi.fn(), attachAuthBridge: vi.fn(), obtainCsrfToken } as unknown as ApiClient;
  let profile = {} as MemberProfileContextValue;
  const retry = vi.fn(() => set({ profile: 'loading' }));
  const wrapper = ({ children }: { children: ReactNode }) => {
    // 실제 Provider처럼 상태가 바뀔 때만 값의 신원이 바뀐다
    if (profile.status !== world.profile) profile = { status: world.profile, retry: retry as () => void } as MemberProfileContextValue;
    return (
      <AuthContext.Provider value={{ state: world.auth } as AuthContextValue}>
        <MemberProfileContext value={profile}>{children}</MemberProfileContext>
      </AuthContext.Provider>
    );
  };
  const events: ChatTopicEvent[] = [];
  const errors: ChatSendError[] = [];
  const onOpen = vi.fn();
  const onDenied = vi.fn();
  const handlers = { onEvent: (event: ChatTopicEvent) => events.push(event), onSendError: (error: ChatSendError) => errors.push(error), onOpen, onDenied };
  const hook = renderHook(() => useChatConnection(client, world.broadcastId, handlers, world.ended), { wrapper });
  function set(next: Partial<World>) {
    Object.assign(world, next);
    act(() => hook.rerender());
  }
  await advance(0);
  return {
    ...hook,
    events,
    errors,
    onOpen,
    onDenied,
    retry,
    obtainCsrfToken,
    view: () => hook.result.current.view,
    set: async (next: Partial<World>) => {
      set(next);
      await advance(0);
    },
  };
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.spyOn(Math, 'random').mockReturnValue(1);
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('연결 하나를 소유한다 (FE-D142)', () => {
  it('구독이 확인되면 connected가 된다', async () => {
    const { view, onOpen } = await setup();
    expect(view()).toEqual({ status: 'connecting' });
    connect();
    expect(last().headersOf('SUBSCRIBE').destination).toBe('/topic/chat/10');
    expect(view()).toMatchObject({ status: 'connected', member: false });
    expect(onOpen).toHaveBeenCalledTimes(1);
  });

  it('방송이 바뀌면 이전 연결을 정리하고 새 방송으로 연결 하나를 연다', async () => {
    const { set } = await setup();
    const first = last();
    connect();
    await set({ broadcastId: 11 });
    connect();
    expect(count()).toBe(2);
    expect(first.commands()).toEqual(['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE', 'DISCONNECT']);
    expect(last().headersOf('SUBSCRIBE').destination).toBe('/topic/chat/11');
  });

  it('화면을 떠나면 연결을 정리하고, 재연결 대기 중이었어도 다시 열지 않는다', async () => {
    const first = await setup();
    connect();
    first.unmount();
    expect(last().commands()).toContain('DISCONNECT');

    const second = await setup();
    drop();
    second.unmount();
    await advance(60_000);
    expect(count()).toBe(2);
  });

  it('인증 초기화 중에는 연결하지 않고, 끝나면 연결 하나를 연다', async () => {
    const { set } = await setup({ auth: { status: 'initializing', epoch: 0, initRequestId: 1, initError: null } });
    expect(count()).toBe(0);
    await set({ auth: anonymous });
    expect(count()).toBe(1);
  });

  it('받은 Topic 이벤트를 마지막에 넘긴 콜백으로 전달한다', async () => {
    const { events } = await setup();
    connect();
    const body = JSON.stringify({ type: 'MESSAGE_DELETED', data: { broadcastId: 10, messageId: 1 } });
    act(() => last().receive(stompFrame('MESSAGE', { destination: '/topic/chat/10', subscription: last().headersOf('SUBSCRIBE').id!, 'message-id': 'm' }, body)));
    expect(events).toEqual([{ type: 'MESSAGE_DELETED', broadcastId: 10, messageId: 1 }]);
  });
});

describe('다시 연결 (FE-D164)', () => {
  it('끊기면 간격을 두고 토큰부터 다시 얻어 연결한다. 연결마다 다른 번호를 준다', async () => {
    const { view, obtainCsrfToken, onOpen } = await setup();
    connect();
    const before = view();
    drop();
    expect(view()).toEqual({ status: 'reconnecting' });
    await advance(999);
    expect(count()).toBe(1);
    await advance(1);
    expect(count()).toBe(2);
    connect();
    expect(view()).toMatchObject({ status: 'connected' });
    expect(view()).not.toEqual(before);
    expect(obtainCsrfToken).toHaveBeenCalledTimes(2);
    expect(onOpen).toHaveBeenCalledTimes(2);
  });

  it('토큰 획득 실패도 실패로 센다', async () => {
    const { view, obtainCsrfToken } = await setup();
    obtainCsrfToken.mockRejectedValueOnce(new Error('csrf'));
    drop();
    await advance(1_000);
    expect(view()).toEqual({ status: 'reconnecting' });
    await advance(1_999);
    expect(count()).toBe(1);
    await advance(1);
    expect(count()).toBe(2);
  });

  it('서버 ERROR로 끊기면 다시 연결하고, 뒤이은 닫힘을 두 번 세지 않는다', async () => {
    await setup();
    connect();
    const ws = last();
    refuse('AUTH_SESSION_STORE_UNAVAILABLE');
    drop(ws);
    await advance(1_000);
    expect(count()).toBe(2);
    await advance(5_000);
    expect(count()).toBe(2);
  });

  it('권한 거부면 바로 멈추고 한 번 알린다. 탭 복귀·온라인으로 재개하지 않고 버튼으로만 다시 시작한다', async () => {
    const { view, onDenied, result } = await setup();
    connect();
    const ws = last();
    refuse('AUTH_ACCESS_DENIED');
    drop(ws);
    expect(view()).toEqual({ status: 'stopped', connectFailed: false });
    expect(onDenied).toHaveBeenCalledTimes(1);
    expect(result.current.canReconnect).toBe(true);

    setVisible(false);
    setVisible(true);
    setOnline(false);
    setOnline(true);
    await advance(60_000);
    expect(count()).toBe(1);

    act(() => result.current.reconnect());
    await advance(0);
    expect(count()).toBe(2);
    expect(view()).toEqual({ status: 'reconnecting' });
    expect(result.current.canReconnect).toBe(false);
  });

  it('숨은 탭과 오프라인에서는 보류하고, 둘 다 풀리면 한 번만 연결한다', async () => {
    await setup();
    connect();
    setVisible(false);
    setOnline(false);
    drop();
    await advance(60_000);
    expect(count()).toBe(1);
    setVisible(true);
    await advance(0);
    expect(count()).toBe(1);
    setOnline(true);
    setVisible(true);
    await advance(0);
    expect(count()).toBe(2);
  });

  it('정상 연결 중의 탭 복귀는 연결을 바꾸지 않는다', async () => {
    const { view } = await setup();
    connect();
    setVisible(false);
    setVisible(true);
    await advance(60_000);
    expect(count()).toBe(1);
    expect(view()).toMatchObject({ status: 'connected' });
  });
});

describe('재연결이 멈춘 원인 (FE-D173·FE-D174)', () => {
  /** n번째 연속 실패 뒤의 대기(FE-D164 (1), 난수 1). */
  const delayAfter = (failures: number) => Math.min(1_000 * 2 ** (failures - 1), 30_000);
  /** 시도를 times번 실패시킨다. 마지막 실패 뒤에는 기다리지 않는다. */
  async function fail(times: number, how: () => void, from = 1) {
    for (let n = from; n < from + times; n += 1) {
      how();
      if (n < 10) await advance(delayAfter(n));
    }
  }
  const connectThen = (how: () => void) => () => {
    connect();
    how();
  };

  it('CONNECTED를 받지 못한 채 끊겨 멈추면 연결할 수 없었다고 알린다(429도 이렇게 보인다)', async () => {
    const { view } = await setup();
    await fail(9, drop);
    expect(view()).toEqual({ status: 'reconnecting' });
    await fail(1, drop, 10);
    expect(view()).toEqual({ status: 'stopped', connectFailed: true });
    expect(count()).toBe(10);
  });

  it('마지막 실패만 본다: 앞의 실패가 연결된 뒤의 끊김이어도 마지막이 CONNECTED 전이면 연결할 수 없었다고 알린다', async () => {
    const { view } = await setup();
    await fail(9, connectThen(drop));
    await fail(1, drop, 10);
    expect(view()).toEqual({ status: 'stopped', connectFailed: true });
  });

  it('연결된 뒤의 끊김으로 멈추면 알리지 않는다', async () => {
    const { view } = await setup();
    await fail(9, drop);
    await fail(1, connectThen(drop), 10);
    expect(view()).toEqual({ status: 'stopped', connectFailed: false });
  });

  it('토큰 획득 실패로 멈추면 알리지 않는다', async () => {
    const { view, obtainCsrfToken } = await setup();
    await fail(8, drop);
    obtainCsrfToken.mockRejectedValueOnce(new Error('csrf'));
    await fail(1, drop, 9);
    expect(count()).toBe(9);
    expect(view()).toEqual({ status: 'stopped', connectFailed: false });
  });

  it('구독 제한 ERROR는 실패로 세어 같은 간격으로 다시 연결하고 10회에서 멈춘다. 뒤이은 닫힘이 원인을 덮지 않는다', async () => {
    const { view, onDenied } = await setup();
    const limited = () => {
      const ws = last();
      refuse('COMMON_TOO_MANY_REQUESTS', ws);
      drop(ws);
    };
    connect();
    limited();
    expect(view()).toEqual({ status: 'reconnecting' });
    await advance(999);
    expect(count()).toBe(1);
    await advance(1);
    expect(count()).toBe(2);
    await fail(9, connectThen(limited), 2);
    expect(view()).toEqual({ status: 'stopped', connectFailed: false });
    expect(onDenied).not.toHaveBeenCalled();
    await advance(60_000);
    expect(count()).toBe(10);
  });

  it('CONNECTED 전에 받은 ERROR도 뒤이은 닫힘이 원인 불명으로 덮지 않는다', async () => {
    const { view } = await setup();
    await fail(9, drop);
    const ws = last();
    act(() => ws.open());
    refuse('AUTH_CSRF_INVALID', ws);
    drop(ws);
    expect(view()).toEqual({ status: 'stopped', connectFailed: false });
  });

  it('다시 연결을 누르면 이전 원인이 사라지고, 다음 멈춤의 원인만 남는다', async () => {
    const { view, result } = await setup();
    await fail(10, drop);
    act(() => result.current.reconnect());
    await advance(0);
    expect(view()).toEqual({ status: 'reconnecting' });
    connect();
    expect(view()).toEqual({ status: 'connected', id: expect.any(Number) as number, member: false });
    refuse('AUTH_ACCESS_DENIED');
    expect(view()).toEqual({ status: 'stopped', connectFailed: false });
  });
});

describe('종료된 방송 (FE-D163)', () => {
  it('처음부터 ENDED면 WebSocket을 열지 않는다', async () => {
    const { view, obtainCsrfToken } = await setup({ ended: true });
    await advance(60_000);
    expect(view()).toEqual({ status: 'closed' });
    expect(obtainCsrfToken).not.toHaveBeenCalled();
    expect(count()).toBe(0);
  });

  it('ENDED가 되면 연결을 닫고 다시 열지 않는다', async () => {
    const { view, set } = await setup();
    connect();
    await set({ ended: true });
    expect(last().commands()).toContain('DISCONNECT');
    expect(view()).toEqual({ status: 'closed' });
    await advance(60_000);
    expect(count()).toBe(1);
  });

  it('재연결 대기·회원 확인 중에 ENDED가 되면 예약한 시도도 없앤다', async () => {
    const waiting = await setup();
    drop();
    await waiting.set({ ended: true });
    await advance(60_000);
    expect(count()).toBe(1);

    const checking = await setup({ auth: member });
    await checking.set({ ended: true });
    await checking.set({ profile: 'ready' });
    expect(count()).toBe(1);
  });
});

describe('인증 (FE-D165)', () => {
  it('확인하는 동안 연결하지 않고, 확인되면 로그인 연결을 열어 보낼 수 있다. 첫 확인은 다시 요청하지 않는다', async () => {
    const { view, set, result, errors, retry } = await setup({ auth: member });
    expect(count()).toBe(0);
    await set({ profile: 'ready' });
    connect();

    expect(queueSubscribed(last())).toBe(true);
    expect(view()).toMatchObject({ status: 'connected', member: true });
    expect(retry).not.toHaveBeenCalled();
    expect(result.current.send('안녕', 'id-1')).toBe(true);
    const id = /id:(.*)/.exec(last().sent.find((f) => f.includes('/user/queue/errors'))!)![1]!;
    act(() => last().receive(stompFrame('MESSAGE', { destination: '/user/queue/errors', subscription: id, 'message-id': 'm' }, '{"code":"A","clientMessageId":"id-1"}')));
    expect(errors).toEqual([{ code: 'A', clientMessageId: 'id-1' }]);
  });

  it('두 번째 시도부터는 회원을 다시 확인한 뒤에 연결한다', async () => {
    const { set, retry, view } = await setup({ auth: member, profile: 'ready' });
    connect();
    drop();
    await advance(1_000);
    expect(retry).toHaveBeenCalledTimes(1);
    expect(count()).toBe(1);
    await set({ profile: 'ready' });
    expect(count()).toBe(2);
    connect();
    expect(view()).toMatchObject({ member: true });
  });

  it('일시 오류로 확인하지 못하면 읽기 전용으로 연결하고 저절로 다시 확인하지 않는다. 다시 연결을 누르면 재확인한다', async () => {
    const { set, retry, view, result } = await setup({ auth: member });
    await set({ profile: 'error' });
    connect();
    expect(queueSubscribed(last())).toBe(false);
    expect(view()).toMatchObject({ status: 'connected', member: false });
    expect(result.current.send('안녕', 'id-1')).toBe(false);
    await advance(120_000);
    expect(retry).not.toHaveBeenCalled();
    expect(result.current.canReconnect).toBe(true);

    act(() => result.current.reconnect());
    await set({ profile: 'ready' });
    connect();
    expect(retry).toHaveBeenCalledTimes(1);
    expect(view()).toMatchObject({ member: true });
    expect(result.current.canReconnect).toBe(false);
    expect(open()).toHaveLength(1 + 1); // 앞 연결은 정상 종료(DISCONNECT) 응답을 기다린다
    expect(FakeWebSocket.instances[0]!.commands()).toContain('DISCONNECT');
  });

  it('비로그인의 읽기 전용 연결에는 다시 연결을 보이지 않는다', async () => {
    const { result } = await setup();
    connect();
    expect(result.current.canReconnect).toBe(false);
  });

  it('로그인하면 새 신분으로 다시 연결한다', async () => {
    const { set, view } = await setup();
    const first = last();
    connect();
    await set({ auth: member, profile: 'loading' });
    expect(first.commands()).toContain('DISCONNECT');
    expect(count()).toBe(1);
    expect(view()).toEqual({ status: 'connecting' });
    await set({ profile: 'ready' });
    expect(count()).toBe(2);
    expect(view()).not.toMatchObject({ status: 'connected' });
    connect();
    expect(view()).toMatchObject({ status: 'connected', member: true });
  });

  it('로그아웃하면 바로 보낼 수 없고 읽기 전용으로 다시 연결한다', async () => {
    const { set, result, view } = await setup({ auth: member, profile: 'ready' });
    connect();
    await set({ auth: { status: 'unauthenticated', epoch: 2, reason: 'initial' }, profile: 'loading' });
    expect(result.current.send('안녕', 'id-1')).toBe(false);
    connect();
    expect(queueSubscribed(last())).toBe(false);
    expect(view()).toMatchObject({ member: false });
  });

  it('회원 확인 중에 세션이 끝나면 읽기 전용 연결 하나만 연다', async () => {
    const { set } = await setup({ auth: member });
    await set({ auth: { status: 'unauthenticated', epoch: 2, reason: 'initial' } });
    expect(count()).toBe(1);
    await set({ profile: 'ready' });
    expect(count()).toBe(1);
  });

  it('멈춘 뒤 인증이 바뀌면 다시 시작한다', async () => {
    const { set, view } = await setup();
    connect();
    refuse('AUTH_ACCESS_DENIED');
    expect(view()).toEqual({ status: 'stopped', connectFailed: false });
    await set({ auth: member, profile: 'ready' });
    expect(count()).toBe(2);
  });

  it('같은 회원의 토큰 갱신과 연결 뒤의 회원 확인 상태 변화는 연결을 바꾸지 않는다', async () => {
    const { set } = await setup({ auth: member, profile: 'ready' });
    connect();
    await set({ auth: { ...member, principal: { memberId: 3, role: 'USER' } } as AuthState<unknown> });
    await set({ profile: 'loading' });
    await set({ profile: 'error' });
    expect(last().commands()).not.toContain('DISCONNECT');
    expect(count()).toBe(1);
  });
});
