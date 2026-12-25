import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { FakeWebSocket, stompFrame } from '../../test/fakeStompSocket';
import { CHAT_CLOSE_TIMEOUT_MS, CONNECT_TIMEOUT_MS, openChatConnection, RECEIPT_TIMEOUT_MS, type ChatConnectionState } from './chatConnection';
import type { ChatSendError } from './chatSend';
import type { ChatTopicEvent } from './chatTopic';

// FE-T104: 연결·구독·정리(FE-D142), 형식 오류 버림(FE-D144), CSRF 토큰(FE-D140). FE-T107: 시간 제한·구독 확인(FE-D164·FE-D167), heartbeat(FE-D168).
// 다시 연결하는 것은 useChatConnection이 정한다.
const MESSAGE = {
  messageId: 1001,
  broadcastId: 10,
  senderId: 3,
  senderNickname: '시청자01',
  messageType: 'TEXT',
  content: '안녕',
  donationAmount: null,
  createdAt: '2026-11-17T01:00:00Z',
};
const CONNECTED = stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' });

function tokenClient(token: () => Promise<string> = () => Promise.resolve('csrf-token')) {
  const obtainCsrfToken = vi.fn<(signal?: AbortSignal) => Promise<string>>(() => token());
  return { client: { request: vi.fn(), attachAuthBridge: vi.fn(), obtainCsrfToken } as unknown as ApiClient, obtainCsrfToken };
}

function open(token?: () => Promise<string>) {
  const { client, obtainCsrfToken } = tokenClient(token);
  const states: ChatConnectionState[] = [];
  const events: ChatTopicEvent[] = [];
  const connection = openChatConnection({
    client,
    broadcastId: 10,
    onEvent: (event) => events.push(event),
    onStateChange: (state) => states.push(state),
  });
  return { connection, states, events, obtainCsrfToken };
}

/** 토큰을 받은 뒤 소켓이 만들어질 때까지 기다린다. */
async function socket(): Promise<FakeWebSocket> {
  await vi.waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
  return FakeWebSocket.instances[0]!;
}

async function connected() {
  const opened = open();
  const ws = await socket();
  ws.open();
  ws.receive(CONNECTED);
  ws.confirmSubscription();
  return { ...opened, ws };
}

const message = (destination: string, body: string) =>
  stompFrame('MESSAGE', { destination, subscription: FakeWebSocket.instances.at(-1)!.headersOf('SUBSCRIBE').id!, 'message-id': 'm-1', 'content-type': 'application/json' }, body);

beforeEach(() => {
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('연결과 구독', () => {
  it('공통 Client로 얻은 토큰을 CONNECT X-XSRF-TOKEN에 싣고, heartbeat는 송수신 10초다', async () => {
    const { ws, obtainCsrfToken } = await connected();

    expect(obtainCsrfToken).toHaveBeenCalledTimes(1);
    expect(new URL(ws.url).pathname).toBe('/ws/chat');
    expect(new URL(ws.url).protocol).toBe('ws:');
    expect(ws.headersOf('CONNECT')).toMatchObject({ 'X-XSRF-TOKEN': 'csrf-token', 'heart-beat': '10000,10000' });
  });

  it('CONNECTED를 받으면 이 방송의 Topic 하나만 구독하고, 구독 확인(RECEIPT)을 받아야 connected가 된다', async () => {
    const { states } = open();
    const ws = await socket();
    ws.open();
    ws.receive(CONNECTED);

    expect(ws.commands()).toEqual(['CONNECT', 'SUBSCRIBE']);
    expect(ws.headersOf('SUBSCRIBE').destination).toBe('/topic/chat/10');
    expect(states).toEqual([{ status: 'connecting' }]);
    ws.confirmSubscription();
    expect(states).toEqual([{ status: 'connecting' }, { status: 'connected' }]);
  });

  it('토큰 획득에 실패하면 WebSocket을 만들지 않고 csrf-unavailable로 끝난다', async () => {
    const { states } = open(() => Promise.reject(new ApiError({ kind: 'network' })));

    await vi.waitFor(() => expect(states.at(-1)).toEqual({ status: 'ended', cause: 'csrf-unavailable' }));
    expect(FakeWebSocket.instances).toHaveLength(0);
  });

  it('새 연결마다 토큰을 다시 얻는다(저장하지 않는다)', async () => {
    const first = open();
    await socket();
    first.connection.close();
    const second = open();

    await vi.waitFor(() => expect(FakeWebSocket.instances).toHaveLength(2));
    expect(first.obtainCsrfToken).toHaveBeenCalledTimes(1);
    expect(second.obtainCsrfToken).toHaveBeenCalledTimes(1);
  });
});

describe('Topic 메시지', () => {
  it('이 방송의 CHAT_MESSAGE를 이벤트로 넘긴다', async () => {
    const { ws, events } = await connected();
    ws.receive(message('/topic/chat/10', JSON.stringify({ type: 'CHAT_MESSAGE', data: MESSAGE })));

    expect(events).toEqual([{ type: 'CHAT_MESSAGE', message: MESSAGE }]);
  });

  it('형식 오류·JSON 파싱 실패·모르는 type은 버리고 연결을 유지한다', async () => {
    const { ws, events, states } = await connected();
    ws.receive(message('/topic/chat/10', '{"type":'));
    ws.receive(message('/topic/chat/10', JSON.stringify({ type: 'CHAT_MESSAGE', data: { ...MESSAGE, messageId: 'x' } })));
    ws.receive(message('/topic/chat/10', JSON.stringify({ type: 'SOMETHING_NEW', data: {} })));

    expect(events).toEqual([]);
    expect(ws.closeCalls).toBe(0);
    expect(states.at(-1)).toEqual({ status: 'connected' });
  });
});

describe('정리', () => {
  it('UNSUBSCRIBE → DISCONNECT 순서로 보내고, RECEIPT를 받으면 WebSocket을 닫는다', async () => {
    const { ws, connection } = await connected();
    connection.close();

    expect(ws.commands()).toEqual(['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE', 'DISCONNECT']);
    expect(ws.headersOf('UNSUBSCRIBE').id).toBe(ws.headersOf('SUBSCRIBE').id);
    ws.receive(stompFrame('RECEIPT', { 'receipt-id': ws.headersOf('DISCONNECT').receipt! }));
    expect(ws.closeCalls).toBeGreaterThan(0);
  });

  it('close는 멱등이다: 두 번 불러도 프레임을 더 보내지 않는다', async () => {
    const { ws, connection } = await connected();
    connection.close();
    connection.close();

    expect(ws.commands().filter((command) => command === 'DISCONNECT')).toHaveLength(1);
    expect(ws.commands().filter((command) => command === 'UNSUBSCRIBE')).toHaveLength(1);
  });

  it('정상 종료(RECEIPT)가 끝나지 않아도 제한 시간 뒤 WebSocket을 닫는다', async () => {
    vi.useFakeTimers();
    const { ws, connection } = await connected();
    connection.close();
    expect(ws.closeCalls).toBe(0);

    await vi.advanceTimersByTimeAsync(CHAT_CLOSE_TIMEOUT_MS);

    expect(ws.closeCalls).toBeGreaterThan(0);
  });

  it('정리 뒤 늦게 도착한 메시지·닫힘은 콜백을 부르지 않는다', async () => {
    const { ws, connection, events, states } = await connected();
    const statesBefore = states.length;
    connection.close();
    ws.receive(message('/topic/chat/10', JSON.stringify({ type: 'CHAT_MESSAGE', data: MESSAGE })));
    ws.serverClose(1006);

    expect(events).toEqual([]);
    expect(states).toHaveLength(statesBefore);
  });

  it('토큰을 기다리는 중에 닫으면 토큰 대기를 취소하고 WebSocket을 만들지 않는다', async () => {
    let resolveToken: (token: string) => void = () => {};
    const { connection, states, obtainCsrfToken } = open(() => new Promise((resolve) => (resolveToken = resolve)));
    connection.close();
    resolveToken('late-token');
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect((obtainCsrfToken.mock.calls[0]?.[0] as AbortSignal | undefined)?.aborted).toBe(true);
    expect(FakeWebSocket.instances).toHaveLength(0);
    expect(states).toEqual([{ status: 'connecting' }]);
  });

  it('핸드셰이크 중에 닫으면 WebSocket을 닫고, 늦게 열려도 CONNECT를 보내지 않는다', async () => {
    const { connection } = open();
    const ws = await socket();
    connection.close();
    ws.open();

    expect(ws.closeCalls).toBeGreaterThan(0);
    expect(ws.commands()).toEqual([]);
  });

  it('CONNECTED를 기다리는 중에 닫으면 SUBSCRIBE를 보내지 않는다', async () => {
    const { connection, states } = open();
    const ws = await socket();
    ws.open();
    connection.close();
    ws.receive(CONNECTED);

    expect(ws.commands()).not.toContain('SUBSCRIBE');
    expect(states).toEqual([{ status: 'connecting' }]);
  });
});

// FE-T106: 로그인 연결만 개인 오류 큐를 구독하고 SEND한다(FE-D159 (3)).
describe('로그인 연결', () => {
  async function connectedMember() {
    const { client } = tokenClient();
    const errors: ChatSendError[] = [];
    const states: ChatConnectionState[] = [];
    const connection = openChatConnection({
      client,
      broadcastId: 10,
      onEvent: () => {},
      onStateChange: (state) => states.push(state),
      onSendError: (error) => errors.push(error),
    });
    const ws = await socket();
    const sentEarly = connection.send('이르다', 'id-0');
    ws.open();
    ws.receive(CONNECTED);
    const sentUnconfirmed = connection.send('아직 이르다', 'id-0');
    ws.confirmSubscription();
    return { connection, ws, errors, sentUnconfirmed, states, sentEarly };
  }
  const subscriptions = (ws: FakeWebSocket) => ws.sent.filter((f) => f.startsWith('SUBSCRIBE\n')).map((f) => /destination:(.*)/.exec(f)![1]);

  it('connected를 알리기 전에 개인 오류 큐와 Topic을 구독하고, 그 뒤에만 SEND한다', async () => {
    const { connection, ws, sentEarly, sentUnconfirmed } = await connectedMember();
    expect(sentEarly).toBe(false);
    expect(sentUnconfirmed).toBe(false);
    expect(subscriptions(ws)).toEqual(['/user/queue/errors', '/topic/chat/10']);

    expect(connection.send('안녕', 'id-1')).toBe(true);

    expect(ws.commands()).toEqual(['CONNECT', 'SUBSCRIBE', 'SUBSCRIBE', 'SEND']);
    expect(ws.headersOf('SEND')).toMatchObject({ destination: '/app/chat/10/send', 'content-type': 'application/json' });
    const body = ws.sent.at(-1)!.split('\n\n')[1]!.replace('\0', '');
    expect(JSON.parse(body)).toEqual({ clientMessageId: 'id-1', content: '안녕' });
  });

  it('개인 오류를 넘기고 형식이 다르면 버린다', async () => {
    const { ws, errors, connection } = await connectedMember();
    const id = /id:(.*)/.exec(ws.sent.find((f) => f.includes('/user/queue/errors'))!)![1]!;
    const receive = (body: string) => ws.receive(stompFrame('MESSAGE', { destination: '/user/queue/errors', subscription: id, 'message-id': 'm' }, body));
    receive('{"code":"CHAT_SEND_BUSY","clientMessageId":"id-1"}');
    receive('{"code":3}');
    expect(errors).toEqual([{ code: 'CHAT_SEND_BUSY', clientMessageId: 'id-1' }]);

    connection.close();
    receive('{"code":"CHAT_SEND_BUSY","clientMessageId":"id-2"}');
    expect(errors).toHaveLength(1);
  });

  it('끊기거나 닫은 뒤에는 SEND하지 않는다', async () => {
    const lost = await connectedMember();
    lost.ws.serverClose(1006);
    expect(lost.connection.send('안녕', 'id-1')).toBe(false);
    FakeWebSocket.instances = [];
    const closed = await connectedMember();
    closed.connection.close();
    expect(closed.connection.send('안녕', 'id-1')).toBe(false);
    expect([...lost.ws.commands(), ...closed.ws.commands()]).not.toContain('SEND');
  });

  it('읽기 전용 연결은 개인 오류 큐를 구독하지 않고 SEND도 하지 않는다', async () => {
    const { connection, ws } = await connected();
    expect(subscriptions(ws)).toEqual(['/topic/chat/10']);
    expect(connection.send('안녕', 'id-1')).toBe(false);
    expect(ws.commands()).toEqual(['CONNECT', 'SUBSCRIBE']);
  });
});

describe('끊김·서버 오류(이 연결은 다시 열지 않는다)', () => {
  it('ERROR 프레임의 message code를 알리고 다시 연결하지 않는다', async () => {
    vi.useFakeTimers();
    const { ws, states } = await connected();
    ws.receive(stompFrame('ERROR', { message: 'AUTH_ACCESS_DENIED' }));
    ws.serverClose(1002);
    await vi.advanceTimersByTimeAsync(60_000);

    expect(states.at(-1)).toEqual({ status: 'ended', cause: 'server-error', code: 'AUTH_ACCESS_DENIED' });
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  it('CONNECTED 전에 닫히면 connect-failed로 알린다(브라우저는 핸드셰이크 거부의 HTTP 상태를 알려 주지 않는다)', async () => {
    vi.useFakeTimers();
    const { states } = open();
    (await socket()).serverClose(1006);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states).toEqual([{ status: 'connecting' }, { status: 'ended', cause: 'connect-failed' }]);
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  it('CONNECTED 전의 ERROR도 code를 알리고, 뒤이은 닫힘이 원인을 바꾸지 않는다', async () => {
    vi.useFakeTimers();
    const { states } = open();
    const ws = await socket();
    ws.open();
    ws.receive(stompFrame('ERROR', { message: 'AUTH_CSRF_INVALID' }));
    ws.serverClose(1002);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states).toEqual([{ status: 'connecting' }, { status: 'ended', cause: 'server-error', code: 'AUTH_CSRF_INVALID' }]);
  });

  it('CONNECTED 뒤 구독 확인 전에 닫히면 connection-lost다', async () => {
    vi.useFakeTimers();
    const { states } = open();
    const ws = await socket();
    ws.open();
    ws.receive(CONNECTED);
    ws.serverClose(1006);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states).toEqual([{ status: 'connecting' }, { status: 'ended', cause: 'connection-lost' }]);
  });

  it('예상하지 못한 닫힘은 connection-lost로 알리고 다시 연결하지 않는다', async () => {
    vi.useFakeTimers();
    const { ws, states } = await connected();
    ws.serverClose(1006);
    await vi.advanceTimersByTimeAsync(60_000);

    expect(states.at(-1)).toEqual({ status: 'ended', cause: 'connection-lost' });
    expect(FakeWebSocket.instances).toHaveLength(1);
  });
});

// FE-T107: 시도 하나는 정해진 시간 안에 끝난다(FE-D164 (3), FE-D167 (1)).
describe('시간 제한과 구독 확인', () => {
  const LOST = { status: 'ended', cause: 'connection-lost' };

  it('구독 ID와 receipt를 연결마다 새로 쓴다', async () => {
    const first = (await connected()).ws.headersOf('SUBSCRIBE');
    FakeWebSocket.instances = [];
    const second = (await connected()).ws.headersOf('SUBSCRIBE');
    expect(first.receipt).toBeTruthy();
    expect(second.id).not.toBe(first.id);
    expect(second.receipt).not.toBe(first.receipt);
  });

  it('10초 안에 CONNECTED가 없으면 소켓을 버리고 끝난다. 늦은 CONNECTED는 무시한다', async () => {
    vi.useFakeTimers();
    const { states } = open();
    const ws = await socket();
    ws.open();
    await vi.advanceTimersByTimeAsync(CONNECT_TIMEOUT_MS - 1_000);
    expect(states).toEqual([{ status: 'connecting' }]);
    await vi.advanceTimersByTimeAsync(1_000);

    expect(states.at(-1)).toEqual({ status: 'ended', cause: 'connect-failed' });
    expect(ws.closeCalls).toBeGreaterThan(0);
    ws.receive(CONNECTED);
    expect(ws.commands()).not.toContain('SUBSCRIBE');
    expect(states).toHaveLength(2);
  });

  it('구독 뒤 5초 안에 RECEIPT가 없으면 끝난다. 늦은 RECEIPT는 무시하고 소켓을 남기지 않는다', async () => {
    vi.useFakeTimers();
    const { states } = open();
    const ws = await socket();
    ws.open();
    ws.receive(CONNECTED);
    await vi.advanceTimersByTimeAsync(RECEIPT_TIMEOUT_MS - 1_000);
    expect(states).toEqual([{ status: 'connecting' }]);
    await vi.advanceTimersByTimeAsync(1_000);

    expect(states.at(-1)).toEqual(LOST);
    ws.confirmSubscription();
    expect(states).toHaveLength(2);
    await vi.advanceTimersByTimeAsync(CHAT_CLOSE_TIMEOUT_MS);
    expect(ws.closeCalls).toBeGreaterThan(0);
  });

  it('확인을 받은 연결은 앞 단계의 시간 제한으로 끊기지 않는다', async () => {
    vi.useFakeTimers();
    const { ws, states } = await connected();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states.at(-1)).toEqual({ status: 'connected' });
    expect(ws.closeCalls).toBe(0);
  });

  it('RECEIPT를 기다리는 중에 닫으면 대기도 정리한다', async () => {
    vi.useFakeTimers();
    const { connection, states } = open();
    const ws = await socket();
    ws.open();
    ws.receive(CONNECTED);
    connection.close();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states).toEqual([{ status: 'connecting' }]);
    expect(vi.getTimerCount()).toBe(0);
  });

  it('서버 heartbeat가 끊기면 소켓의 닫힘을 기다리지 않고 끊김으로 알린다', async () => {
    vi.useFakeTimers();
    const { states } = open();
    const ws = await socket();
    ws.open();
    ws.receive(stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '10000,10000' }));
    ws.confirmSubscription();
    await vi.advanceTimersByTimeAsync(15_000);
    ws.receive('\n');
    await vi.advanceTimersByTimeAsync(15_000);
    expect(states.at(-1)).toEqual({ status: 'connected' });
    await vi.advanceTimersByTimeAsync(20_000);
    expect(states.at(-1)).toEqual(LOST);
  });
});
