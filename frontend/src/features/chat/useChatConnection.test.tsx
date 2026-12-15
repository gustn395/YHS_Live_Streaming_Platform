import { act, renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { FakeWebSocket, stompFrame } from '../../test/fakeStompSocket';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import type { AuthState } from '../auth/authState';
import type { ChatTopicEvent } from './chatTopic';
import { MemberProfileContext, type MemberProfileContextValue } from '../profile/memberProfileContext';
import type { ChatSendError } from './chatSend';
import { useChatConnection } from './useChatConnection';

// FE-T104·FE-D142: 방송 화면이 연결 하나를 소유한다. 방송 전환·이탈 때 정리하고, 인증 세대가 바뀌면 닫되 새로 열지 않는다.
const CONNECTED = stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' });
const client = {
  request: vi.fn(),
  attachAuthBridge: vi.fn(),
  obtainCsrfToken: () => Promise.resolve('csrf-token'),
} as unknown as ApiClient;

const anonymous: AuthState<unknown> = { status: 'unauthenticated', epoch: 0, reason: 'initial' };

function setup(initial: { broadcastId: number; auth: AuthState<unknown> }) {
  let auth = initial.auth;
  let profile: MemberProfileContextValue['status'] = 'loading';
  const wrapper = ({ children }: { children: ReactNode }) => (
    <AuthContext.Provider value={{ state: auth } as AuthContextValue}>
      <MemberProfileContext value={{ status: profile } as MemberProfileContextValue}>{children}</MemberProfileContext>
    </AuthContext.Provider>
  );
  const events: ChatTopicEvent[] = [];
  const errors: ChatSendError[] = [];
  const handlers = { onEvent: (event: ChatTopicEvent) => events.push(event), onSendError: (error: ChatSendError) => errors.push(error) };
  const hook = renderHook(({ broadcastId }) => useChatConnection(client, broadcastId, handlers), {
    wrapper,
    initialProps: { broadcastId: initial.broadcastId },
  });
  return {
    ...hook,
    events,
    errors,
    setProfile(next: MemberProfileContextValue['status'], nextAuth = auth) {
      auth = nextAuth;
      profile = next;
      hook.rerender({ broadcastId: initial.broadcastId });
    },
    setAuth(next: AuthState<unknown>, broadcastId = initial.broadcastId) {
      auth = next;
      hook.rerender({ broadcastId });
    },
  };
}

/** 소켓이 n개가 될 때까지 기다린다. */
async function sockets(count: number): Promise<FakeWebSocket[]> {
  await vi.waitFor(() => expect(FakeWebSocket.instances).toHaveLength(count));
  return FakeWebSocket.instances;
}

/** 새 연결이 생길 기회(토큰 획득 등 비동기)를 충분히 준다. */
const settle = () => act(() => new Promise((resolve) => setTimeout(resolve, 20)));

function connect(ws: FakeWebSocket) {
  act(() => {
    ws.open();
    ws.receive(CONNECTED);
  });
}

beforeEach(() => {
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
});
afterEach(() => {
  vi.unstubAllGlobals();
});

describe('useChatConnection', () => {
  it('방송 하나에 연결 하나를 열고 상태를 돌려준다', async () => {
    const { result } = setup({ broadcastId: 10, auth: anonymous });
    expect(result.current.view).toEqual({ status: 'connecting' });

    const [ws] = await sockets(1);
    connect(ws!);

    expect(ws!.headersOf('SUBSCRIBE').destination).toBe('/topic/chat/10');
    expect(result.current.view).toEqual({ status: 'connected' });
  });

  it('방송이 바뀌면 이전 연결을 정리하고 새 방송으로 연결 하나를 연다', async () => {
    const { rerender } = setup({ broadcastId: 10, auth: anonymous });
    const [first] = await sockets(1);
    connect(first!);

    rerender({ broadcastId: 11 });
    const [, second] = await sockets(2);
    connect(second!);

    expect(first!.commands()).toEqual(['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE', 'DISCONNECT']);
    expect(second!.headersOf('SUBSCRIBE').destination).toBe('/topic/chat/11');
  });

  it('화면을 떠나면(언마운트) 연결을 정리한다', async () => {
    const { unmount } = setup({ broadcastId: 10, auth: anonymous });
    const [ws] = await sockets(1);
    connect(ws!);

    unmount();

    expect(ws!.commands()).toContain('DISCONNECT');
  });

  it('인증 세대가 바뀌면 연결을 닫고 auth-changed로 끝나며, 새 연결을 만들지 않는다', async () => {
    const { result, setAuth } = setup({ broadcastId: 10, auth: anonymous });
    const [ws] = await sockets(1);
    connect(ws!);

    setAuth({ status: 'authenticated', epoch: 1, principal: {} });
    await settle();

    expect(ws!.commands()).toContain('DISCONNECT');
    expect(result.current.view).toEqual({ status: 'ended', cause: 'auth-changed' });
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  it('연결 수립 중(핸드셰이크)에 세대가 바뀌어도 정리하고 auth-changed로 끝나며, 새 연결을 만들지 않는다', async () => {
    const { result, setAuth } = setup({ broadcastId: 10, auth: anonymous });
    const [ws] = await sockets(1);

    setAuth({ status: 'authenticated', epoch: 1, principal: {} });
    act(() => ws!.open());
    await settle();

    expect(ws!.commands()).not.toContain('SUBSCRIBE');
    expect(ws!.readyState).not.toBe(FakeWebSocket.OPEN);
    expect(result.current.view).toEqual({ status: 'ended', cause: 'auth-changed' });
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  it('서버 ERROR로 이미 끝난 연결은 세대가 바뀌어도 그 code를 유지한다', async () => {
    const { result, setAuth } = setup({ broadcastId: 10, auth: anonymous });
    const [ws] = await sockets(1);
    connect(ws!);
    act(() => ws!.receive(stompFrame('ERROR', { message: 'AUTH_ACCESS_DENIED' })));
    expect(result.current.view).toEqual({ status: 'ended', cause: 'server-error', code: 'AUTH_ACCESS_DENIED' });

    setAuth({ status: 'authenticated', epoch: 1, principal: {} });
    await settle();

    expect(result.current.view).toEqual({ status: 'ended', cause: 'server-error', code: 'AUTH_ACCESS_DENIED' });
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  it('세대가 같은 상태 변경(회원 정보 갱신)은 연결을 닫지 않는다', async () => {
    const authenticated: AuthState<unknown> = { status: 'authenticated', epoch: 1, principal: { nickname: 'a' } };
    const { result, setAuth } = setup({ broadcastId: 10, auth: authenticated });
    const [ws] = await sockets(1);
    connect(ws!);

    setAuth({ ...authenticated, principal: { nickname: 'b' } });
    await settle();

    expect(ws!.commands()).not.toContain('DISCONNECT');
    expect(result.current.view).toEqual({ status: 'connected' });
  });

  it('세대 변경으로 닫힌 뒤 방송이 바뀌면 새 연결을 연다(방송 전환과 구분)', async () => {
    const { setAuth, rerender } = setup({ broadcastId: 10, auth: anonymous });
    await sockets(1);
    setAuth({ status: 'authenticated', epoch: 1, principal: {} });
    await settle();

    rerender({ broadcastId: 11 });

    const [, second] = await sockets(2);
    connect(second!);
    expect(second!.headersOf('SUBSCRIBE').destination).toBe('/topic/chat/11');
  });

  it('방송 전환과 세대 변경이 함께 오면 새 세대로 연결 하나만 연다', async () => {
    const { result, setAuth } = setup({ broadcastId: 10, auth: anonymous });
    await sockets(1);

    setAuth({ status: 'authenticated', epoch: 1, principal: {} }, 11);
    const [, second] = await sockets(2);
    connect(second!);
    await settle();

    expect(FakeWebSocket.instances).toHaveLength(2);
    expect(result.current.view).toEqual({ status: 'connected' });
  });

  it('인증 초기화 중에는 연결하지 않고, 끝나면(세대가 올라도) 연결 하나를 연다', async () => {
    const { result, setAuth } = setup({ broadcastId: 10, auth: { status: 'initializing', epoch: 0, initRequestId: 1, initError: null } });
    await settle();
    expect(FakeWebSocket.instances).toHaveLength(0);

    setAuth({ status: 'authenticated', epoch: 1, principal: {} });
    const [ws] = await sockets(1);
    connect(ws!);
    await settle();

    expect(FakeWebSocket.instances).toHaveLength(1);
    expect(result.current.view).toEqual({ status: 'connected' });
  });

  it('받은 Topic 이벤트를 마지막에 넘긴 콜백으로 전달한다', async () => {
    const { events } = setup({ broadcastId: 10, auth: anonymous });
    const [ws] = await sockets(1);
    connect(ws!);
    const data = { messageId: 1, broadcastId: 10, senderId: 3, senderNickname: 'n', messageType: 'TEXT', content: 'c', createdAt: '2026-11-17T01:00:00Z' };

    act(() => ws!.receive(stompFrame('MESSAGE', { destination: '/topic/chat/10', subscription: 'sub-0', 'message-id': 'm' }, JSON.stringify({ type: 'CHAT_MESSAGE', data }))));

    expect(events).toEqual([{ type: 'CHAT_MESSAGE', message: data }]);
  });
});

// FE-T106·FE-D159: 로그인 상태면 회원 확인(MemberProfileProvider)이 끝난 뒤에 연결하고, 확인된 회원만 로그인 연결을 쓴다.
describe('연결 전 회원 확인', () => {
  const member: AuthState<unknown> = { status: 'authenticated', epoch: 1, principal: { memberId: 3, role: 'USER' } };
  const queueSubscribed = (ws: FakeWebSocket) => ws.sent.some((frame) => frame.includes('destination:/user/queue/errors'));

  it('확인하는 동안 연결하지 않고, 확인되면 로그인 연결을 열어 보낼 수 있다', async () => {
    const { result, setProfile, errors } = setup({ broadcastId: 10, auth: member });
    await settle();
    expect(FakeWebSocket.instances).toHaveLength(0);
    expect(result.current.member).toBeNull();

    setProfile('ready');
    const [ws] = await sockets(1);
    connect(ws!);

    expect(queueSubscribed(ws!)).toBe(true);
    expect(result.current.member).toBe(true);
    expect(result.current.send('안녕', 'id-1')).toBe(true);
    const id = /id:(.*)/.exec(ws!.sent.find((f) => f.includes('/user/queue/errors'))!)![1]!;
    act(() => ws!.receive(stompFrame('MESSAGE', { destination: '/user/queue/errors', subscription: id, 'message-id': 'm' }, '{"code":"A","clientMessageId":"id-1"}')));
    expect(errors).toEqual([{ code: 'A', clientMessageId: 'id-1' }]);
  });

  it('일시적 오류로 확인하지 못하면 읽기 전용으로 연결한다', async () => {
    const { result, setProfile } = setup({ broadcastId: 10, auth: member });
    setProfile('error');
    const [ws] = await sockets(1);
    connect(ws!);

    expect(queueSubscribed(ws!)).toBe(false);
    expect(result.current.member).toBe(false);
    expect(result.current.send('안녕', 'id-1')).toBe(false);
    expect(ws!.commands()).not.toContain('SEND');
  });

  it('확인 중 세션이 끝나면 읽기 전용으로 연결 하나만 연다', async () => {
    const { result, setProfile } = setup({ broadcastId: 10, auth: member });
    await settle();
    setProfile('loading', { status: 'unauthenticated', epoch: 2, reason: 'initial' });
    const [ws] = await sockets(1);
    connect(ws!);
    await settle();

    expect(FakeWebSocket.instances).toHaveLength(1);
    expect(queueSubscribed(ws!)).toBe(false);
    expect(result.current.view).toEqual({ status: 'connected' });
  });

  it('연결한 뒤의 회원 확인 상태 변화는 연결을 바꾸지 않는다', async () => {
    const { setProfile } = setup({ broadcastId: 10, auth: member });
    setProfile('ready');
    const [ws] = await sockets(1);
    connect(ws!);
    setProfile('loading');
    setProfile('error');
    await settle();

    expect(ws!.commands()).not.toContain('DISCONNECT');
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  it('비로그인이 로그인해도 닫기만 하고 다시 열지 않는다(재연결은 CH-FE-04)', async () => {
    const { result, setProfile } = setup({ broadcastId: 10, auth: anonymous });
    const [ws] = await sockets(1);
    connect(ws!);
    setProfile('loading', member);
    setProfile('ready', member);
    await settle();

    expect(result.current.view).toEqual({ status: 'ended', cause: 'auth-changed' });
    expect(result.current.send('안녕', 'id-1')).toBe(false);
    expect(FakeWebSocket.instances).toHaveLength(1);
  });
});
