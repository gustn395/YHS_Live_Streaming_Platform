import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/apiError';
import { chatMessage, createChatHarness, donationMessage, historyPage } from '../../test/chatHarness';
import { FakeWebSocket } from '../../test/fakeStompSocket';
import { ChatPanel } from './ChatPanel';
import { CHAT_TEXT as T } from './chatText';
import { CONNECTION_COUNT_POLL_MS } from './useChatConnectionCount';
import { HISTORY_WAIT_MS } from './useChatLog';

// FE-T105: 채팅 패널 화면(FE-D149~FE-D152). jsdom은 배치를 계산하지 않으므로 줄 높이 20px·보이는 높이 100px을 흉내 낸다. 실제 배치는 E2E-21.
const LINE = 20;
const VIEW = 100;
let chat: ReturnType<typeof createChatHarness>;
const onStatusSignal = vi.fn();
const onBroadcastDeleted = vi.fn();

const log = () => screen.getByRole('log');
const lines = () => within(log()).queryAllByRole('listitem');
const texts = () => lines().map((li) => li.querySelector('[data-part="content"]')!.textContent);
const bottom = () => lines().length * LINE - VIEW;
const button = (name: string) => screen.queryByRole('button', { name });
/** 연결 종료와 조회 실패 안내(그 아래 삭제·전송 안내는 ChatComposer.test.tsx). */
const notices = () => screen.getAllByRole('status').slice(0, 2).map((el) => el.textContent);

function scrollTo(top: number) {
  log().scrollTop = top;
  fireEvent.scroll(log());
}
const descending = (from: number, count: number) => Array.from({ length: count }, (_, i) => from - i);

async function open(ids = descending(120, 20), older = true) {
  render(<ChatPanel client={chat.client} broadcastId={7} ownerId={9} status="LIVE" loginHref="/login" onStatusSignal={onStatusSignal} onBroadcastDeleted={onBroadcastDeleted} />, { wrapper: chat.wrapper });
  await act(() => vi.advanceTimersByTimeAsync(0));
  await chat.connect();
  await chat.calls[0]!.resolve(historyPage(ids, older));
}

beforeEach(() => {
  chat = createChatHarness();
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
  vi.useFakeTimers();
  vi.spyOn(HTMLElement.prototype, 'offsetTop', 'get').mockImplementation(function (this: HTMLElement) {
    return this.tagName === 'LI' ? [...this.parentElement!.children].indexOf(this) * LINE : 0;
  });
  vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(LINE);
  vi.spyOn(Element.prototype, 'clientHeight', 'get').mockReturnValue(VIEW);
  vi.spyOn(Element.prototype, 'scrollHeight', 'get').mockImplementation(function (this: Element) {
    return this.querySelectorAll('li').length * LINE;
  });
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('메시지 표시 (FE-D152)', () => {
  it('닉네임·본문·시각을 보이고, 목록은 키보드로 갈 수 있으며 새 메시지를 자동으로 읽지 않는다', async () => {
    await open([2, 1], false);
    expect(texts()).toEqual(['메시지 1', '메시지 2']);
    expect(lines()[0]).toHaveTextContent('시청자');
    expect(lines()[0]!.querySelector('time')).toHaveAttribute('dateTime', '2026-12-15T01:02:03Z');
    expect(log()).toHaveAttribute('aria-live', 'off');
    expect(log()).toHaveAttribute('tabindex', '0');
    expect(screen.getByRole('heading', { name: T.title })).toBeInTheDocument();
  });

  it('본문과 닉네임의 HTML은 요소로 만들지 않고 글자 그대로 보인다 (CHAT-19)', async () => {
    await open([1], false);
    const html = '<img src=x onerror="alert(1)"><script>alert(2)</script>';
    await chat.live(2, { content: html, senderNickname: '<b>굵게</b>' });
    expect(texts()[1]).toBe(html);
    expect(lines()[1]).toHaveTextContent('<b>굵게</b>');
    expect(log().querySelector('img, script, b')).toBeNull();
  });

  it('첫 조회 중에는 불러오는 중을, 메시지가 없으면 빈 안내를 보인다', async () => {
    render(<ChatPanel client={chat.client} broadcastId={7} ownerId={9} status="LIVE" loginHref="/login" onStatusSignal={onStatusSignal} onBroadcastDeleted={onBroadcastDeleted} />, { wrapper: chat.wrapper });
    await act(() => vi.advanceTimersByTimeAsync(0));
    expect(log()).toHaveTextContent(T.loading);
    await chat.connect();
    await chat.calls[0]!.resolve(historyPage([]));
    expect(log()).toHaveTextContent(T.empty);
    expect(button(T.older)).toBeNull();
  });
});

// FE-T110. 실제 배치(가로 넘침)는 E2E-22.
describe('후원 메시지 표시 (FE-D231)', () => {
  const line = (messageId: number) => log().querySelector(`[data-message-id="${messageId}"]`)!;
  const part = (messageId: number, name: string) => line(messageId).querySelector(`[data-part="${name}"]`);

  it('실시간 후원을 "후원" 글자·닉네임·금액·메시지·시각과 함께 보인다', async () => {
    await open([1], false);
    await chat.live(2, donationMessage(2, { senderNickname: '후원자', content: '응원합니다', donationAmount: 1_000_000 }));
    expect(line(2)).toHaveTextContent(/^후원 후원자 1,000,000원 응원합니다 /);
    expect(line(2).querySelector('time')).toHaveAttribute('dateTime', '2026-12-15T01:02:03Z');
  });

  it('기록으로 받은 메시지 없는 후원은 메시지 자리만 생략하고, 후원만 있어도 빈 안내를 보이지 않는다', async () => {
    await open([], false);
    await chat.disconnect();
    await act(() => vi.advanceTimersByTimeAsync(1_000));
    await chat.connect();
    await chat.calls[1]!.resolve({ items: [donationMessage(3)], hasNext: false, nextCursor: null });
    expect(line(3)).toHaveTextContent(/^후원 시청자 5,000원 /);
    expect(part(3, 'content')).toBeNull();
    expect(screen.queryByText(T.empty)).toBeNull();
  });

  it('닉네임과 메시지는 글자 그대로 넣고 글 방향을 격리해 금액의 자리를 바꾸지 않는다', async () => {
    await open([1], false);
    const html = '<img src=x onerror="alert(1)">';
    await chat.live(2, donationMessage(2, { senderNickname: '\u202e<b>역순</b>', content: html }));
    expect(part(2, 'content')).toHaveTextContent(html);
    expect(log().querySelector('img, b')).toBeNull();
    expect([...line(2).querySelectorAll('bdi')].map((el) => el.textContent)).toEqual(['\u202e<b>역순</b>', html]);
  });

  it('TEXT 줄은 그대로다', async () => {
    await open([1], false);
    await chat.live(2, donationMessage(2));
    expect(line(1).querySelector('bdi')).toBeNull();
    expect(part(1, 'amount')).toBeNull();
    expect([...line(1).children].map((el) => el.tagName)).toEqual(['SPAN', 'SPAN', 'TIME']);
    expect(line(1)).not.toHaveTextContent('후원');
    expect(line(1).className).not.toBe(line(2).className);
  });

  it('위를 볼 때 후원이 오면 화면을 움직이지 않고 새 메시지 버튼을 보인다', async () => {
    await open();
    scrollTo(0);
    await chat.live(121, donationMessage(121));
    expect(log().scrollTop).toBe(0);
    expect(button(T.newMessages)).toBeInTheDocument();
  });
});

describe('스크롤 (FE-D149)', () => {
  it('맨 아래를 볼 때는 새 메시지를 따라간다', async () => {
    await open();
    expect(log().scrollTop).toBe(20 * LINE);
    scrollTo(bottom());
    await chat.live(121);
    expect(log().scrollTop).toBe(21 * LINE);
    expect(button(T.newMessages)).toBeNull();
  });

  it('위를 볼 때는 화면을 움직이지 않고 새 메시지 버튼을 보인다. 누르면 맨 아래로 간다', async () => {
    await open();
    scrollTo(100);
    expect(button(T.newMessages)).toBeNull();
    await chat.live(121);
    expect(log().scrollTop).toBe(100);
    fireEvent.click(button(T.newMessages)!);
    expect(log().scrollTop).toBe(21 * LINE);
    expect(button(T.newMessages)).toBeNull();
    expect(log()).toHaveFocus();
  });

  it('위를 볼 때 앞선 ID가 늦게 전파돼도 새 메시지 버튼을 보인다', async () => {
    await open();
    await chat.live(122);
    scrollTo(100);
    await chat.live(121);
    expect(texts().slice(-2)).toEqual(['메시지 121', '메시지 122']);
    expect(button(T.newMessages)).toBeInTheDocument();
  });

  it('누르지 않았는데 포커스가 있던 버튼이 사라지면 포커스를 목록에 남긴다', async () => {
    await open();
    scrollTo(100);
    await chat.live(121);
    button(T.newMessages)!.focus();
    scrollTo(bottom());
    expect(button(T.newMessages)).toBeNull();
    expect(log()).toHaveFocus();
  });

  it('이전 기록을 불러오는 사이 새 메시지가 와도 보던 메시지의 위치를 유지한다', async () => {
    await open();
    scrollTo(45); // 세 번째 줄(위쪽 5px이 가려짐)이 첫 줄
    fireEvent.click(button(T.older)!);
    expect(button(T.older)).toHaveAttribute('aria-disabled', 'true');
    await chat.live(121);
    await chat.calls[1]!.resolve(historyPage(descending(100, 30), true));
    expect(lines()).toHaveLength(51);
    expect(log().scrollTop).toBe(45 + 30 * LINE);
  });

  it('더 오래된 기록이 없어 버튼이 사라지면 포커스를 목록에 남긴다', async () => {
    await open();
    scrollTo(0);
    button(T.older)!.focus();
    fireEvent.click(button(T.older)!);
    await chat.calls[1]!.resolve(historyPage([100]));
    expect(button(T.older)).toBeNull();
    expect(log()).toHaveFocus();
  });

  it('조회하는 사이 다른 곳으로 옮긴 포커스는 빼앗지 않는다', async () => {
    render(<input aria-label="다른 입력" />);
    await open();
    fireEvent.click(button(T.older)!);
    screen.getByLabelText('다른 입력').focus();
    await chat.calls[1]!.resolve(historyPage([100]));
    expect(screen.getByLabelText('다른 입력')).toHaveFocus();
  });
});

describe('보관 건수 (FE-D150)', () => {
  it('과거를 보는 동안에는 500건을 넘어도 두고, 맨 아래로 돌아오면 500건으로 줄인다', async () => {
    await open(descending(1_000, 500), false);
    scrollTo(0);
    await chat.live(1_001);
    await chat.live(1_002);
    expect(lines()).toHaveLength(502);
    expect(button(T.older)).toBeNull();
    scrollTo(bottom());
    expect(lines()).toHaveLength(500);
    expect(texts()[0]).toBe('메시지 503');
    // 제거한 기록은 다시 불러올 수 있다
    scrollTo(0);
    fireEvent.click(button(T.older)!);
    expect(chat.calls[1]!.before).toBe(503);
    await chat.calls[1]!.resolve(historyPage([502, 501]));
    expect(texts().slice(0, 3)).toEqual(['메시지 501', '메시지 502', '메시지 503']);
  });

  it('맨 아래에서 이전 채팅을 부르면 맨 위로 이동해, 조회 중 새 메시지가 와도 불러온 기록을 지우지 않는다', async () => {
    await open(descending(1_000, 500), true);
    fireEvent.click(button(T.older)!);
    expect(log().scrollTop).toBe(0);
    await chat.live(1_001);
    await chat.calls[1]!.resolve(historyPage(descending(500, 30), true));
    expect(lines()).toHaveLength(531);
    expect(texts()[0]).toBe('메시지 471');
    expect(log().scrollTop).toBe(30 * LINE);
    expect(button(T.newMessages)).toBeInTheDocument();
  });

  it('맨 아래를 볼 때 새 메시지가 오면 500건을 유지한다', async () => {
    await open(descending(1_000, 500), false);
    await chat.live(1_001);
    expect(lines()).toHaveLength(500);
    expect(texts().at(-1)).toBe('메시지 1001');
  });
});

describe('채팅 접속자 수 (FE-D170~FE-D172)', () => {
  const basis = () => screen.queryByText(T.connectionsBasis);

  it('첫 응답 전에는 숫자가 없고, 응답이 오면 제목 줄에 연결 기준과 함께 보인다. 자동으로 읽는 영역에는 넣지 않는다', async () => {
    await open([2, 1], false);
    expect(chat.counts.map(({ path }) => path)).toEqual(['/v1/broadcasts/7/chats/connections']);
    expect(screen.queryByText(/^채팅 접속/)).toBeNull();
    expect(basis()).toBeNull();
    await chat.counts[0]!.resolve(0);
    const shown = screen.getByText(T.connections(0));
    expect(basis()).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: T.title }).parentElement).toContainElement(shown);
    expect(shown.closest('[role="status"], [role="alert"], [role="log"], [aria-live]')).toBeNull();
  });

  it('정상 조회 이력이 없으면 확인 불가를, 있으면 마지막 값을 보인다', async () => {
    await open([1], false);
    await chat.counts[0]!.resolve(null);
    expect(screen.getByText(T.connectionsUnknown)).toBeInTheDocument();
    expect(basis()).toBeNull();
    await act(() => vi.advanceTimersByTimeAsync(CONNECTION_COUNT_POLL_MS));
    await chat.counts[1]!.resolve(4);
    await act(() => vi.advanceTimersByTimeAsync(CONNECTION_COUNT_POLL_MS));
    await chat.counts[2]!.reject();
    expect(screen.getByText(T.connections(4))).toBeInTheDocument();
    expect(screen.queryByText(T.connectionsUnknown)).toBeNull();
  });

  it('조회 실패와 방송 없음 404는 채팅 연결·기록·방송 상태에 영향을 주지 않는다', async () => {
    await open([2, 1], false);
    await chat.counts[0]!.reject();
    await act(() => vi.advanceTimersByTimeAsync(CONNECTION_COUNT_POLL_MS));
    await chat.counts[1]!.reject(new ApiError({ kind: 'http', status: 404, problem: { code: 'BROADCAST_NOT_FOUND' } } as ApiError['failure']));
    expect(screen.queryByText(/^채팅 접속/)).toBeNull();
    expect(notices()).toEqual(['', '']);
    expect(FakeWebSocket.instances).toHaveLength(1);
    expect(chat.socket().commands()).not.toContain('DISCONNECT');
    await chat.live(3);
    expect(texts()).toEqual(['메시지 1', '메시지 2', '메시지 3']);
    expect(onStatusSignal).not.toHaveBeenCalled();
    expect(onBroadcastDeleted).not.toHaveBeenCalled();
  });

  it('READY·LIVE·INTERRUPTED 전이로 요청을 더하지 않고, ENDED가 되면 숨기고 멈춘다', async () => {
    const panel = (status: 'READY' | 'LIVE' | 'INTERRUPTED' | 'ENDED') => (
      <ChatPanel client={chat.client} broadcastId={7} ownerId={9} status={status} loginHref="/login" onStatusSignal={onStatusSignal} onBroadcastDeleted={onBroadcastDeleted} />
    );
    const { rerender } = render(panel('READY'), { wrapper: chat.wrapper });
    await act(() => vi.advanceTimersByTimeAsync(0));
    await chat.counts[0]!.resolve(3);
    for (const status of ['LIVE', 'INTERRUPTED', 'LIVE'] as const) {
      rerender(panel(status));
      await act(() => vi.advanceTimersByTimeAsync(0));
    }
    expect(chat.counts).toHaveLength(1);
    expect(screen.getByText(T.connections(3))).toBeInTheDocument();
    rerender(panel('ENDED'));
    await act(() => vi.advanceTimersByTimeAsync(CONNECTION_COUNT_POLL_MS * 2));
    expect(screen.queryByText(/^채팅 접속/)).toBeNull();
    expect(chat.counts).toHaveLength(1);
  });

  it('STOMP 연결이 멈춰도 계속 조회한다', async () => {
    await open([1], false);
    await chat.stompError('AUTH_ACCESS_DENIED');
    await chat.counts[0]!.resolve(2);
    await act(() => vi.advanceTimersByTimeAsync(CONNECTION_COUNT_POLL_MS));
    await chat.counts[1]!.resolve(1);
    expect(notices()).toEqual([T.stopped, '']);
    expect(screen.getByText(T.connections(1))).toBeInTheDocument();
  });
});

describe('실패 안내 (FE-D151·FE-D152)', () => {
  it('CONNECTED를 받지 못하고 멈추면 가능한 원인을 덧붙이고, 다시 시도하면 바로 지운다 (FE-D173)', async () => {
    vi.spyOn(Math, 'random').mockReturnValue(1);
    render(<ChatPanel client={chat.client} broadcastId={7} ownerId={9} status="LIVE" loginHref="/login" onStatusSignal={onStatusSignal} onBroadcastDeleted={onBroadcastDeleted} />, { wrapper: chat.wrapper });
    await act(() => vi.advanceTimersByTimeAsync(0));
    for (let failures = 1; failures < 10; failures += 1) {
      await chat.disconnect();
      expect(notices()[0]).toBe(T.reconnecting);
      await act(() => vi.advanceTimersByTimeAsync(Math.min(1_000 * 2 ** (failures - 1), 30_000)));
    }
    await chat.disconnect();
    expect(notices()[0]).toBe(`${T.stopped} ${T.connectFailed}`);
    fireEvent.click(button(T.reconnect)!);
    expect(notices()[0]).toBe(T.reconnecting);
    await act(() => vi.advanceTimersByTimeAsync(0));
    await chat.connect();
    expect(notices()[0]).toBe('');
    // 다음에 다른 원인으로 멈추면 이전 안내가 돌아오지 않는다
    await chat.stompError('AUTH_ACCESS_DENIED');
    expect(notices()[0]).toBe(T.stopped);
  });

  it('연결이 끊기면 메시지를 유지하고 다시 연결하고 있음을 안내한다. 시도를 되풀이해도 문구는 그대로다', async () => {
    await open([2, 1], false);
    expect(notices()).toEqual(['', '']);
    await chat.disconnect();
    expect(notices()).toEqual([T.reconnecting, '']);
    expect(texts()).toEqual(['메시지 1', '메시지 2']);
    expect(screen.queryAllByRole('button')).toHaveLength(0);
    await act(() => vi.advanceTimersByTimeAsync(1_000));
    expect(FakeWebSocket.instances).toHaveLength(2);
    expect(notices()).toEqual([T.reconnecting, '']);
    await chat.connect();
    expect(notices()).toEqual(['', '']);
  });

  it('재연결이 멈추면 다시 연결 버튼을 보이고, 누르면 포커스를 목록에 두고 다시 연결한다', async () => {
    await open([2, 1], false);
    await chat.stompError('AUTH_ACCESS_DENIED');
    expect(notices()).toEqual([T.stopped, '']);
    fireEvent.click(button(T.reconnect)!);
    await act(() => vi.advanceTimersByTimeAsync(1_000));
    expect(log()).toHaveFocus();
    expect(FakeWebSocket.instances).toHaveLength(2);
    expect(button(T.reconnect)).toBeNull();
    expect(onStatusSignal).toHaveBeenCalledTimes(1);
  });

  it('방송 삭제 알림을 화면에 바로 전한다', async () => {
    await open([1], false);
    await chat.broadcastDeleted();
    expect(onBroadcastDeleted).toHaveBeenCalledTimes(1);
  });

  it('최신 조회가 실패하면 연결과 따로 안내하고 다시 시도한다', async () => {
    render(<ChatPanel client={chat.client} broadcastId={7} ownerId={9} status="LIVE" loginHref="/login" onStatusSignal={onStatusSignal} onBroadcastDeleted={onBroadcastDeleted} />, { wrapper: chat.wrapper });
    await act(() => vi.advanceTimersByTimeAsync(0));
    await chat.connect();
    await chat.calls[0]!.reject();
    expect(notices()).toEqual(['', T.latestFailed]);
    expect(log()).not.toHaveTextContent(T.empty);
    fireEvent.click(button(T.retry)!);
    // 다시 실패했을 때도 읽어 주도록 조회하는 동안 문구를 비운다
    expect(notices()).toEqual(['', '']);
    expect(log()).toHaveFocus();
    await chat.calls[1]!.resolve(historyPage([1]));
    expect(texts()).toEqual(['메시지 1']);
    expect(button(T.retry)).toBeNull();
  });

  it('이전 기록 조회가 실패하면 메시지를 유지하고 같은 자리에서 다시 시도한다', async () => {
    await open([2, 1], true);
    fireEvent.click(button(T.older)!);
    await chat.calls[1]!.reject();
    expect(notices()).toEqual(['', T.olderFailed]);
    expect(texts()).toEqual(['메시지 1', '메시지 2']);
    fireEvent.click(button(T.olderRetry)!);
    expect(chat.calls[2]!.before).toBe(1);
    await chat.calls[2]!.resolve({ ...historyPage([]), items: [chatMessage(1)] });
    expect(notices()).toEqual(['', '']);
  });

  it('최신 조회 실패를 안내하는 중에도 이전 기록 조회 실패를 안내한다', async () => {
    render(<ChatPanel client={chat.client} broadcastId={7} ownerId={9} status="LIVE" loginHref="/login" onStatusSignal={onStatusSignal} onBroadcastDeleted={onBroadcastDeleted} />, { wrapper: chat.wrapper });
    await act(() => vi.advanceTimersByTimeAsync(HISTORY_WAIT_MS));
    await chat.calls[0]!.resolve(historyPage([2, 1], true));
    await chat.connect();
    await chat.calls[1]!.reject();
    fireEvent.click(button(T.older)!);
    await chat.calls[2]!.reject();
    expect(notices()[1]).toContain(T.latestFailed);
    expect(notices()[1]).toContain(T.olderFailed);
  });
});
