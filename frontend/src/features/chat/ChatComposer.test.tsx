import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/apiError';
import { chatMessage, createChatHarness, donationMessage, historyPage, memberAuth, recoveredPage } from '../../test/chatHarness';
import { FakeWebSocket } from '../../test/fakeStompSocket';
import { ChatPanel } from './ChatPanel';
import { CHAT_TEXT as T, SEND_ERROR_TEXT } from './chatText';
import { RECOVERY_LIMIT_MS } from './chatRecovery';
import { SEND_RESULT_WAIT_MS } from './useChatComposer';
import { SPREAD_MS } from './useChatLog';

// FE-T106: 메시지 작성·삭제·오류 처리 화면(FE-D155~FE-D160). FE-T107: 연결이 끊긴 전송의 결과 확인(FE-D166), 복구 중 전송 차단(FE-D167 (6)). 로그인 회원은 3, 방송 소유자는 9다.
let chat: ReturnType<typeof createChatHarness>;
let view: ReturnType<typeof render>;
let props: { broadcastId: number; status: 'READY' | 'LIVE' | 'INTERRUPTED' | 'ENDED' };

const panel = () => (
  <ChatPanel
    key={props.broadcastId}
    client={chat.client}
    ownerId={9}
    loginHref="/login?from=%2Fbroadcasts%2F7"
    onStatusSignal={() => {}}
    onBroadcastDeleted={() => {}}
    {...props}
  />
);
const rerender = async () => {
  view.rerender(panel());
  await act(() => vi.advanceTimersByTimeAsync(0));
};
const input = () => screen.getByRole<HTMLInputElement>('textbox', { name: T.input });
const button = (name: string | RegExp) => screen.queryByRole('button', { name });
const type = (value: string) => fireEvent.change(input(), { target: { value } });
const press = (name: string) => fireEvent.click(button(name)!);
const texts = () =>
  within(screen.getByRole('log'))
    .queryAllByRole('listitem')
    .map((li) => li.querySelector('[data-part="content"]')!.textContent);
const notices = () => screen.getAllByRole('status').map((el) => el.textContent).join(' ');
const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
/** 보낸 메시지가 실시간으로 돌아온다. */
const echo = (messageId: number, content: string, senderId = 3) => chat.live(messageId, { content, senderId });

async function open(options: Parameters<typeof createChatHarness>[0] = { auth: memberAuth() }, history = historyPage([10, 9])) {
  chat = createChatHarness(options);
  view = render(panel(), { wrapper: (p) => chat.wrapper(p) });
  chat.onProfileChange(() => view.rerender(panel()));
  await act(() => vi.advanceTimersByTimeAsync(0));
  await chat.connect();
  await chat.calls[0]!.resolve(history);
}
/** 끊긴 뒤 첫 대기(최대 1초)와 회원 재확인을 거쳐 다시 연결한다. */
async function reconnect() {
  await wait(1_000);
  await chat.settleProfile('ready');
  await wait(0);
  await chat.connect();
}
async function send(content: string) {
  type(content);
  press(T.send);
  await act(async () => {});
}

beforeEach(() => {
  props = { broadcastId: 7, status: 'LIVE' };
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
  vi.useFakeTimers();
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('전송과 결과 판정 (FE-D155)', () => {
  it('앞뒤 공백을 뺀 본문을 보내고, 같은 회원·본문의 새 메시지가 오면 입력창을 비운다', async () => {
    await open();
    await send('  안녕 ');
    expect(chat.sent()).toEqual([{ clientMessageId: expect.any(String) as string, content: '안녕' }]);
    expect(input()).toHaveValue('  안녕 ');
    await echo(11, '안녕');
    expect(input()).toHaveValue('');
    expect(texts()).toContain('안녕');
  });

  it('결과가 나오기 전에는 고치거나 다시 보낼 수 없다', async () => {
    await open();
    await send('안녕');
    expect(input()).toHaveAttribute('readonly');
    fireEvent.keyDown(input(), { key: 'Enter' });
    fireEvent.click(button(T.sending)!);
    expect(chat.sent()).toHaveLength(1);
  });

  it('전송 전에 알던 메시지, 다른 회원·다른 본문의 메시지로는 성공으로 보지 않는다', async () => {
    await open(undefined, { ...historyPage([10]), items: [chatMessage(10, { content: '안녕' })] });
    await send('안녕');
    await echo(10, '안녕');
    await echo(11, '안녕', 4);
    await echo(12, '안녕!');
    expect(input()).toHaveValue('안녕');
  });

  it('삭제로 목록에서 사라진 최대 ID도 기준으로 남는다', async () => {
    await open();
    await chat.live(50, { senderId: 4 });
    await chat.deleted(50);
    await send('안녕');
    await echo(40, '안녕');
    expect(input()).toHaveValue('안녕');
    await echo(51, '안녕');
    expect(input()).toHaveValue('');
  });

  it('5초 안에 결과가 없으면 최신 기록을 한 번 조회하고, 찾은 메시지 한 건만 목록에 더한다', async () => {
    await open(undefined, historyPage([10, 9], true));
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS - 1);
    expect(chat.calls).toHaveLength(1);
    await wait(1);
    expect(chat.calls).toHaveLength(2);
    expect(chat.calls[1]!.before).toBeUndefined();
    await chat.calls[1]!.resolve({ items: [chatMessage(40, { content: '안녕' }), chatMessage(39)], hasNext: true, nextCursor: 39 });
    expect(input()).toHaveValue('');
    expect(texts()).toEqual(['메시지 9', '메시지 10', '안녕']);
    // 커서는 첫 조회의 것 그대로다
    press(T.older);
    expect(chat.calls[2]!.before).toBe(9);
  });

  it('조회에서 찾은 메시지가 이미 삭제됐으면 성공으로 보되 목록에 넣지 않는다', async () => {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.deleted(40);
    await chat.calls[1]!.resolve({ ...historyPage([]), items: [chatMessage(40, { content: '안녕' })] });
    expect(input()).toHaveValue('');
    expect(texts()).not.toContain('안녕');
  });

  it('삭제 알림이 먼저 온 내 메시지도 저장된 것이므로 성공으로 보되 목록에 넣지 않는다', async () => {
    await open();
    await send('안녕');
    await chat.deleted(11);
    await echo(11, '안녕');
    expect(input()).toHaveValue('');
    expect(texts()).not.toContain('안녕');
  });

  it.each([
    ['찾지 못하면', () => chat.calls[1]!.resolve(historyPage([10, 9]))],
    ['조회에 실패하면', () => chat.calls[1]!.reject()],
  ])('%s 다시 보내기를 보이고, 고치지 않은 내용은 같은 ID와 첫 기준으로 보낸다', async (_name, finish) => {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await finish();
    expect(notices()).toContain(T.unknownResult);
    expect(input()).toHaveValue('안녕');
    // 다른 회원의 메시지로 최대 ID가 올라도 첫 전송의 기준을 쓴다
    await echo(20, '다른 글', 4);
    press(T.resend);
    expect(chat.sent()).toHaveLength(2);
    expect(chat.sent()[1]).toEqual(chat.sent()[0]);
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[2]!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' })] });
    expect(input()).toHaveValue('');
  });

  it('결과를 모를 때 고쳐서 보내면 새 ID를 쓴다', async () => {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.reject();
    type('안녕하세요');
    press(T.send);
    expect(chat.sent()[1]!.clientMessageId).not.toBe(chat.sent()[0]!.clientMessageId);
  });

  it('결과를 모르는 동안 늦게 도착해도 성공으로 보되, 고치던 내용은 지우지 않는다', async () => {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.reject();
    type('다른 내용');
    await echo(11, '안녕');
    expect(input()).toHaveValue('다른 내용');
    expect(notices()).not.toContain(T.unknownResult);
  });

  it('기록을 아직 못 받았으면 조회로 추정하지 않지만, 실시간 메시지로는 판정한다', async () => {
    chat = createChatHarness({ auth: memberAuth() });
    view = render(panel(), { wrapper: (p) => chat.wrapper(p) });
    await act(() => vi.advanceTimersByTimeAsync(0));
    await chat.connect();
    await chat.calls[0]!.reject();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls.at(-1)!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' })] });
    expect(notices()).toContain(T.unknownResult);
    await echo(12, '안녕');
    expect(input()).toHaveValue('');
  });

  it('같은 ID로 다시 보낸 뒤 첫 요청의 늦은 오류가 와도, 그 뒤 도착한 메시지로 성공을 판정한다', async () => {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.reject();
    press(T.resend);
    await chat.sendError('CHAT_SEND_BUSY', chat.sent()[0]!.clientMessageId);
    expect(notices()).toContain(SEND_ERROR_TEXT.CHAT_SEND_BUSY);
    await echo(11, '안녕');
    expect(input()).toHaveValue('');
    expect(notices()).not.toContain(SEND_ERROR_TEXT.CHAT_SEND_BUSY);
  });

  it('전송 제한 개인 오류는 전송만 안내하고 연결을 유지한다. 같은 code의 STOMP ERROR는 연결을 다시 연다 (FE-D174)', async () => {
    vi.spyOn(Math, 'random').mockReturnValue(1);
    await open();
    await send('안녕');
    await chat.sendError('COMMON_TOO_MANY_REQUESTS', chat.sent()[0]!.clientMessageId);
    expect(notices()).toContain(SEND_ERROR_TEXT.COMMON_TOO_MANY_REQUESTS);
    expect(input()).toHaveValue('안녕');
    await wait(30_000);
    expect(FakeWebSocket.instances).toHaveLength(1);
    expect(chat.socket().commands()).not.toContain('DISCONNECT');
    expect(notices()).not.toContain(T.reconnecting);

    await chat.stompError('COMMON_TOO_MANY_REQUESTS');
    expect(notices()).toContain(T.reconnecting);
    await wait(1_000);
    await chat.settleProfile('ready');
    expect(FakeWebSocket.instances).toHaveLength(2);
  });

  /** 첫 전송의 결과를 확인하지 못한 채 같은 ID로 다시 보낸다. */
  async function resendUnknown() {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.reject();
    press(T.resend);
  }
  const retryError = () => chat.sendError('COMMON_TOO_MANY_REQUESTS', chat.sent()[0]!.clientMessageId);
  const tooMany = SEND_ERROR_TEXT.COMMON_TOO_MANY_REQUESTS;

  it('결과 미확정 재시도의 타이머 대기 중 개인 오류가 와도 예정된 조회로 첫 전송의 저장을 확인한다', async () => {
    await resendUnknown();
    await wait(SEND_RESULT_WAIT_MS - 1);
    await retryError();
    expect(notices()).toContain(tooMany);
    expect(chat.calls).toHaveLength(2);
    await wait(1);
    expect(chat.calls).toHaveLength(3);
    await chat.calls[2]!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' })] });
    expect(input()).toHaveValue('');
    expect(notices()).not.toContain(tooMany);
    expect(chat.sent()).toHaveLength(2);
  });

  it('결과 미확정 재시도의 조회 진행 중 개인 오류가 와도 조회를 중단하지 않는다', async () => {
    await resendUnknown();
    await wait(SEND_RESULT_WAIT_MS);
    await retryError();
    expect(notices()).toContain(tooMany);
    expect(chat.calls[2]!.signal.aborted).toBe(false);
    await chat.calls[2]!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' })] });
    expect(input()).toHaveValue('');
    expect(chat.sent()).toHaveLength(2);
  });

  it('결과 미확정 재시도에서 끝내 찾지 못하면 오류와 결과 불명을 함께 안내하고, 그 다음 재시도도 미확정으로 다룬다', async () => {
    await resendUnknown();
    await retryError();
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[2]!.resolve(historyPage([10, 9]));
    expect(notices()).toContain(`${tooMany} ${T.unknownResult}`);
    expect(chat.sent()).toHaveLength(2);
    // 확인이 끝난 뒤 늦게 온 오류도 저장 여부를 확정하지 않는다
    await retryError();
    expect(notices()).toContain(`${tooMany} ${T.unknownResult}`);
    press(T.resend);
    expect(chat.sent()[2]).toEqual(chat.sent()[0]);
    await retryError();
    await wait(SEND_RESULT_WAIT_MS);
    expect(chat.calls).toHaveLength(4);
  });

  it('결과 미확정 재시도라도 ID 충돌은 바로 확정하고 조회하지 않는다', async () => {
    await resendUnknown();
    await chat.sendError('CHAT_MESSAGE_ID_CONFLICT', chat.sent()[0]!.clientMessageId);
    expect(notices()).toContain(SEND_ERROR_TEXT.CHAT_MESSAGE_ID_CONFLICT);
    await wait(60_000);
    expect(chat.calls).toHaveLength(2);
    press(T.send);
    expect(chat.sent()[2]!.clientMessageId).not.toBe(chat.sent()[0]!.clientMessageId);
  });

  it('삭제 알림으로만 안 메시지가 늦게 와도 새 전송의 성공으로 보지 않는다', async () => {
    await open();
    await chat.deleted(50);
    await send('안녕');
    await echo(50, '안녕');
    expect(input()).toHaveValue('안녕');
    await echo(51, '안녕');
    expect(input()).toHaveValue('');
  });

  it('이전 전송의 타이머·오류·늦은 조회 응답은 새 전송을 바꾸지 않는다', async () => {
    await open();
    await send('첫째');
    await wait(SEND_RESULT_WAIT_MS);
    const late = chat.calls[1]!;
    await echo(11, '첫째');
    expect(late.signal.aborted).toBe(true);
    await wait(3_000);
    await send('둘째');
    await late.resolve({ ...historyPage([]), items: [chatMessage(12, { content: '둘째' })] });
    await chat.sendError('CHAT_SEND_BUSY', chat.sent()[0]!.clientMessageId);
    await wait(SEND_RESULT_WAIT_MS - 1);
    expect(chat.calls).toHaveLength(2);
    expect(input()).toHaveValue('둘째');
    expect(button(T.sending)).not.toBeNull();
    expect(notices()).not.toContain(SEND_ERROR_TEXT.CHAT_SEND_BUSY);
  });
});

describe('개인 오류 (FE-D157 (3))', () => {
  it.each(Object.entries(SEND_ERROR_TEXT))('%s를 안내하고 내용을 유지하며 자동으로 다시 보내지 않는다', async (code, text) => {
    await open();
    await send('안녕');
    await chat.sendError(code, chat.sent()[0]!.clientMessageId);
    expect(notices()).toContain(text);
    expect(input()).toHaveValue('안녕');
    expect(input()).not.toHaveAttribute('readonly');
    await wait(60_000);
    expect(chat.sent()).toHaveLength(1);
    expect(chat.calls).toHaveLength(1);
  });

  it('모르는 code는 일반 안내를 보인다', async () => {
    await open();
    await send('안녕');
    await chat.sendError('SOMETHING_NEW', chat.sent()[0]!.clientMessageId);
    expect(notices()).toContain(T.sendFailed);
  });

  it('오류 뒤 고치지 않고 다시 보내면 같은 ID, ID 충돌 뒤에는 누를 때 새 ID를 쓴다', async () => {
    await open();
    await send('안녕');
    const first = chat.sent()[0]!.clientMessageId;
    await chat.sendError('CHAT_SEND_BUSY', first);
    press(T.resend);
    expect(chat.sent()[1]!.clientMessageId).toBe(first);
    await chat.sendError('CHAT_MESSAGE_ID_CONFLICT', first);
    await wait(60_000);
    expect(chat.sent()).toHaveLength(2);
    press(T.send);
    expect(chat.sent()[2]!.clientMessageId).not.toBe(first);
  });

  it('ID가 null인 오류는 안내만 하고 결과 확인 절차를 계속한다', async () => {
    await open();
    await send('안녕');
    await chat.sendError('COMMON_INVALID_INPUT', null);
    expect(notices()).toContain(T.unmatchedError);
    expect(button(T.sending)).not.toBeNull();
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' })] });
    expect(input()).toHaveValue('');
    expect(notices()).not.toContain(T.unmatchedError);
  });
});

describe('결과를 모르는 동안의 개인 오류', () => {
  it('ID가 null이면 안내하되 다시 보내기를 그대로 둔다', async () => {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.reject();
    await chat.sendError('COMMON_INVALID_INPUT', null);
    expect(notices()).toContain(T.unmatchedError);
    expect(notices()).toContain(T.unknownResult);
    expect(button(T.resend)).not.toBeNull();
  });
});

describe('이전 입력 내용 복원 (FE-D156)', () => {
  it('성공 추정 뒤 입력창이 비어 있을 때만 복원할 수 있고, 다음 전송 때 버린다', async () => {
    await open();
    expect(button(T.restore)).toBeNull();
    await send(' 안녕');
    await echo(11, '안녕');
    type('새 글');
    expect(button(T.restore)).toBeNull();
    type('');
    press(T.restore);
    expect(input()).toHaveValue(' 안녕');
    expect(input()).toHaveFocus();
    type('새 글');
    press(T.send);
    await chat.sendError('CHAT_SEND_BUSY', chat.sent()[1]!.clientMessageId);
    type('');
    expect(button(T.restore)).toBeNull();
  });

  it('고치는 동안 늦게 성공해도 보낸 내용을 보관하고, 작성 중인 내용을 비운 뒤 복원할 수 있다', async () => {
    await open();
    await send(' 안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.reject();
    type('다른 내용');
    await echo(11, '안녕');
    expect(input()).toHaveValue('다른 내용');
    expect(button(T.restore)).toBeNull();
    type('');
    press(T.restore);
    expect(input()).toHaveValue(' 안녕');
  });

  it('복원해서 다시 보내면 새 메시지다', async () => {
    await open();
    await send('안녕');
    await echo(11, '안녕');
    press(T.restore);
    press(T.send);
    expect(chat.sent()[1]!.clientMessageId).not.toBe(chat.sent()[0]!.clientMessageId);
    await echo(11, '안녕');
    expect(input()).toHaveValue('안녕');
  });

  it.each([
    ['회원 변경', memberAuth(4, 2)],
    ['같은 회원의 새 로그인', memberAuth(3, 2)],
  ])('%s 때 입력·복구 데이터·전송 상태를 모두 버린다', async (_name, next) => {
    await open();
    await send('첫째');
    await echo(11, '첫째');
    await send('둘째');
    chat.auth.state = next;
    await rerender();
    expect(input()).toHaveValue('');
    expect(button(T.restore)).toBeNull();
    await wait(SEND_RESULT_WAIT_MS * 2);
    expect(chat.calls).toHaveLength(1);
  });

  it('로그아웃하면 입력 영역이 사라지고, 방송을 바꾸면 새로 시작하며 이전 타이머가 남지 않는다', async () => {
    await open();
    await send('안녕');
    props = { ...props, broadcastId: 8 };
    await rerender();
    expect(input()).toHaveValue('');
    const before = chat.calls.filter((c) => c.path.includes('/7/')).length;
    await wait(SEND_RESULT_WAIT_MS * 2);
    expect(chat.calls.filter((c) => c.path.includes('/7/'))).toHaveLength(before);

    chat.auth.state = { status: 'unauthenticated', epoch: 2, reason: 'initial' };
    await rerender();
    expect(screen.queryByRole('textbox')).toBeNull();
  });

  it('다시 연결하는 동안 입력 내용을 유지하고 보낼 수 없다', async () => {
    await open();
    type('쓰던 글');
    await chat.disconnect();
    expect(input()).toHaveValue('쓰던 글');
    expect(notices()).toContain(T.reconnecting);
    expect(button(T.send)).toHaveAttribute('aria-disabled', 'true');
    press(T.send);
    expect(notices()).not.toContain(T.unknownResult);
    expect(chat.sent()).toEqual([]);
  });
});

describe('보낸 뒤 연결이 끊긴 전송 (FE-D166)', () => {
  /** 안녕을 보내고 결과가 오기 전에 끊긴다. */
  async function interrupted() {
    await open();
    await send('안녕');
    const [first] = chat.sent();
    await chat.disconnect();
    return first!;
  }
  async function reconnected() {
    await reconnect();
    return chat.calls.at(-1)!;
  }
  const mine = (messageId: number) => ({ ...recoveredPage([9, 10]), items: [chatMessage(9), chatMessage(10), chatMessage(messageId, { content: '안녕' })] });

  it('끊긴 동안 결과 확인 조회를 하지 않고, 복구에서 찾으면 성공으로 본다. 자동으로 다시 보내지 않는다', async () => {
    await interrupted();
    await wait(400);
    expect(chat.calls).toHaveLength(1);
    expect(input()).toHaveAttribute('readonly');
    const recovery = await reconnected();
    await wait(SEND_RESULT_WAIT_MS * 2);
    expect(chat.calls).toHaveLength(2);
    await recovery.resolve(mine(11));
    expect(input()).toHaveValue('');
    expect(texts()).toContain('안녕');
    expect(chat.sent()).toEqual([]);
  });

  it('복구에 없으면 다시 보내기를 보이고, 같은 요청 ID와 첫 기준을 쓴다', async () => {
    const first = await interrupted();
    const recovery = await reconnected();
    await recovery.resolve(recoveredPage([9, 10, 30]));
    expect(notices()).toContain(T.unknownResult);
    expect(chat.sent()).toEqual([]);
    press(T.resend);
    expect(chat.sent()).toEqual([first]);
    // 복구로 최대 ID가 30이 됐어도 첫 전송 때의 기준(10)으로 찾는다
    await echo(20, '안녕');
    expect(input()).toHaveValue('');
  });

  it('복구가 실패하면 최신 기록을 한 번 조회해 확인한다', async () => {
    await interrupted();
    await (await reconnected()).reject();
    expect(chat.calls).toHaveLength(3);
    expect(chat.calls[2]).toMatchObject({ before: undefined, after: undefined });
    await chat.calls[2]!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' })] });
    expect(input()).toHaveValue('');
  });

  it('최신 기록으로 다시 구성했으면 그 페이지로 확인하고 따로 조회하지 않는다', async () => {
    await interrupted();
    await reconnected();
    await wait(RECOVERY_LIMIT_MS);
    expect(chat.calls).toHaveLength(3);
    await chat.calls[2]!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' })] });
    expect(input()).toHaveValue('');
    await wait(SEND_RESULT_WAIT_MS * 2);
    expect(chat.calls).toHaveLength(3);
  });

  it('재연결이 멈추면 한 번 조회해 확인하고, 찾지 못하면 입력을 풀어 준다', async () => {
    await open();
    await send('안녕');
    await chat.stompError('AUTH_ACCESS_DENIED');
    expect(chat.calls).toHaveLength(2);
    await chat.calls[1]!.resolve(historyPage([10, 9]));
    expect(notices()).toContain(T.unknownResult);
    expect(input()).not.toHaveAttribute('readonly');
  });

  it('ENDED면 마지막 최신 기록 조회로 확인하고 따로 조회하지 않는다', async () => {
    await open();
    await send('안녕');
    props = { ...props, status: 'ENDED' };
    await rerender();
    await wait(SPREAD_MS);
    expect(chat.calls).toHaveLength(2);
    await chat.calls[1]!.resolve({ ...historyPage([]), items: [chatMessage(11, { content: '안녕' }), chatMessage(10)] });
    expect(input()).toHaveValue('');
    await wait(SEND_RESULT_WAIT_MS * 2);
    expect(chat.calls).toHaveLength(2);
  });

  it('ENDED의 마지막 조회가 실패하면 결과를 모른다고 안내하고 입력을 풀어 준다', async () => {
    await open();
    await send('안녕');
    props = { ...props, status: 'ENDED' };
    await rerender();
    await wait(SPREAD_MS);
    await chat.calls[1]!.reject();
    expect(notices()).toContain(T.unknownResult);
    expect(input()).not.toHaveAttribute('readonly');
    expect(chat.calls).toHaveLength(2);
  });

  it('끊긴 적 없는 전송은 그 사이 다시 한 복구의 결과로 판정하지 않는다', async () => {
    await open();
    await chat.disconnect();
    await (await reconnected()).reject();
    await send('안녕');
    press(T.retry);
    await chat.calls.at(-1)!.resolve(recoveredPage([9, 10]));
    expect(notices()).not.toContain(T.unknownResult);
    expect(input()).toHaveAttribute('readonly');
    await echo(11, '안녕');
    expect(input()).toHaveValue('');
  });

  it('진행 중이던 확인 조회는 끊길 때 취소하고 늦은 응답을 무시한다', async () => {
    await open();
    await send('안녕');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.disconnect();
    expect(chat.calls[1]!.signal.aborted).toBe(true);
    await chat.calls[1]!.reject();
    expect(notices()).not.toContain(T.unknownResult);
    await (await reconnected()).resolve(mine(11));
    expect(input()).toHaveValue('');
  });

  it.each<[string, () => void]>([
    ['인증이 바뀌면', () => (chat.auth.state = memberAuth(4, 2))],
    ['방송이 바뀌면', () => (props = { ...props, broadcastId: 8 })],
  ])('끊긴 뒤 %s 결과를 확인하지 않고 버린다', async (_name, change) => {
    await interrupted();
    change();
    await rerender();
    expect(input()).toHaveValue('');
    await chat.connect();
    for (const call of chat.calls.slice(1)) await call.resolve(mine(11));
    expect(button(T.restore)).toBeNull();
    expect(notices()).not.toContain(T.unknownResult);
  });

  it('화면이 사라지면(이탈·방송 삭제) 확인 조회를 하지 않는다', async () => {
    await interrupted();
    view.unmount();
    await wait(60_000);
    expect(chat.calls).toHaveLength(1);
  });
});

describe('입력 규칙 (FE-D157)', () => {
  it('공백을 뺀 코드 포인트 수를 보이고, 300자를 넘으면 자르지 않고 막는다', async () => {
    await open();
    type(` ${'😀'.repeat(300)} `);
    expect(screen.getByText('300/300')).toBeInTheDocument();
    expect(button(T.send)).toHaveAttribute('aria-disabled', 'false');
    type('😀'.repeat(301));
    expect(screen.getByText('301/300')).toBeInTheDocument();
    expect(input()).toHaveAttribute('aria-invalid', 'true');
    expect(input()).toHaveAccessibleDescription(expect.stringContaining(T.tooLong) as string);
    press(T.send);
    fireEvent.keyDown(input(), { key: 'Enter' });
    expect(chat.sent()).toEqual([]);
    expect(input().value).toHaveLength(602);
  });

  it('빈 내용과 공백뿐인 내용은 보내지 않는다', async () => {
    await open();
    press(T.send);
    type(' \u3000 ');
    press(T.send);
    expect(chat.sent()).toEqual([]);
  });

  it('Enter로 보내되 한글 조합 중의 Enter로는 보내지 않는다', async () => {
    await open();
    type('안녕');
    fireEvent.keyDown(input(), { key: 'Enter', isComposing: true });
    fireEvent.keyDown(input(), { key: 'Enter', keyCode: 229 });
    expect(chat.sent()).toEqual([]);
    fireEvent.keyDown(input(), { key: 'Enter' });
    expect(chat.sent()).toHaveLength(1);
  });
});

describe('입력 영역과 전송 허용 조건 (FE-D158)', () => {
  it('비로그인은 입력창 대신 로그인 안내와 링크를 본다', async () => {
    await open({});
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(button(T.send)).toBeNull();
    expect(screen.getByText(T.loginRequired)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: T.login })).toHaveAttribute('href', '/login?from=%2Fbroadcasts%2F7');
    expect(button(T.delete)).toBeNull();
  });

  it.each(['READY', 'INTERRUPTED'] as const)('%s 방송이면 이유를 보이고 보내지 않으며, LIVE가 되면 쓰던 내용을 보낼 수 있다', async (status) => {
    props = { ...props, status };
    await open();
    type('안녕');
    expect(screen.getByText(T.notLive)).toBeInTheDocument();
    press(T.send);
    expect(chat.sent()).toEqual([]);
    props = { ...props, status: 'LIVE' };
    await rerender();
    press(T.send);
    expect(chat.sent()).toHaveLength(1);
  });

  it('ENDED면 이유를 보이고 보내지 않는다', async () => {
    chat = createChatHarness({ auth: memberAuth() });
    props = { ...props, status: 'ENDED' };
    view = render(panel(), { wrapper: (p) => chat.wrapper(p) });
    await wait(0);
    type('안녕');
    expect(screen.getByText(T.notLive)).toBeInTheDocument();
    expect(button(T.send)).toHaveAttribute('aria-disabled', 'true');
    expect(FakeWebSocket.instances).toHaveLength(0);
  });

  it('연결됐어도 복구가 끝나기 전에는 이유를 보이고 보내지 않는다', async () => {
    await open();
    type('안녕');
    await chat.disconnect();
    await reconnect();
    expect(screen.getByText(T.syncing)).toBeInTheDocument();
    press(T.send);
    expect(chat.sent()).toEqual([]);
    await chat.calls[1]!.resolve(recoveredPage([9, 10]));
    expect(screen.queryByText(T.syncing)).toBeNull();
    press(T.send);
    expect(chat.sent()).toHaveLength(1);
  });

  it('회원을 확인하지 못한 읽기 전용 연결이면 이유와 다시 연결을 보이고, 누르면 다시 확인해 보낼 수 있다', async () => {
    await open({ auth: memberAuth(), profile: 'error' });
    type('안녕');
    expect(screen.getByText(T.readOnlyUnchecked)).toBeInTheDocument();
    press(T.send);
    expect(chat.sent()).toEqual([]);

    press(T.reconnect);
    expect(chat.profileChecks.count).toBe(1);
    expect(screen.getByRole('log')).toHaveFocus();
    await chat.settleProfile('ready');
    await wait(0);
    await chat.connect();
    await chat.calls.at(-1)!.resolve(recoveredPage([9, 10]));
    expect(input()).toHaveValue('안녕');
    press(T.send);
    expect(chat.sent()).toHaveLength(1);
  });

  it('연결하기 전에는 연결 중임을 보인다', async () => {
    chat = createChatHarness({ auth: memberAuth(), profile: 'loading' });
    view = render(panel(), { wrapper: (p) => chat.wrapper(p) });
    await act(() => vi.advanceTimersByTimeAsync(0));
    expect(FakeWebSocket.instances).toHaveLength(0);
    expect(screen.getByText(T.connecting)).toBeInTheDocument();
  });
});

describe('인증 초기화', () => {
  it('진행 중이면 확인 중임을 보이고, 실패했으면 읽기 전용으로 연결하고 이유를 보인다', async () => {
    chat = createChatHarness({ auth: { status: 'initializing', epoch: 0, initRequestId: 1, initError: null } });
    view = render(panel(), { wrapper: (p) => chat.wrapper(p) });
    await act(() => vi.advanceTimersByTimeAsync(0));
    expect(screen.getByText(T.checkingLogin)).toBeInTheDocument();
    expect(FakeWebSocket.instances).toHaveLength(0);

    chat.auth.state = { status: 'initializing', epoch: 0, initRequestId: 1, initError: { kind: 'deadline' } };
    await rerender();
    expect(FakeWebSocket.instances).toHaveLength(1);
    await chat.connect();
    expect(chat.socket().commands()).toEqual(['CONNECT', 'SUBSCRIBE']);
    expect(screen.getByText(T.readOnly)).toBeInTheDocument();
    expect(screen.queryByText(T.checkingLogin)).toBeNull();
  });
});

// 후원자는 회원 3이지만 응답에는 회원 ID가 없다(CH-D077). 닉네임이 같아도 본인으로 보지 않는다(FE-D232).
describe('후원 메시지 삭제 (FE-D232·FE-D233)', () => {
  const CONFIRM = '이 후원 메시지를 채팅에서 삭제할까요? 후원은 취소되지 않으며, 삭제한 메시지는 되돌릴 수 없습니다.';
  const DELETE = '나의 후원 메시지 삭제';
  const history = { ...historyPage([]), items: [donationMessage(12, { senderNickname: '나', content: '응원' }), chatMessage(11, { senderNickname: '나' })] };
  const confirmDelete = async () => {
    press(DELETE);
    press(T.delete);
    await act(async () => {});
  };

  it.each([
    ['후원자 본인', { auth: memberAuth(3) }],
    ['다른 회원', { auth: memberAuth(4) }],
    ['비로그인', {}],
  ])('%s에게는 삭제 버튼이 없다', async (_who, options) => {
    await open(options, history);
    expect(texts()).toEqual(['메시지 11', '응원']);
    expect(button(/후원 메시지 삭제$/)).toBeNull();
  });

  it('방송 소유자는 후원 전용 문구를 확인한다. 취소하면 요청하지 않는다', async () => {
    await open({ auth: memberAuth(9) }, history);
    press(DELETE);
    expect(screen.getByRole('group', { name: CONFIRM })).toHaveTextContent(CONFIRM);
    press(T.deleteCancel);
    expect(screen.queryByText(CONFIRM)).toBeNull();
    expect(chat.deletes).toHaveLength(0);
    expect(button(DELETE)).toHaveFocus();
  });

  it('소유자가 지운 후원 메시지는 늦은 실시간 메시지로 다시 보이지 않는다', async () => {
    await open({ auth: memberAuth(9) }, history);
    await confirmDelete();
    expect(chat.deletes.map((d) => d.path)).toEqual(['/v1/broadcasts/7/chats/12']);
    await chat.deletes[0]!.resolve();
    await chat.deleted(12);
    await chat.live(12, donationMessage(12, { content: '응원' }));
    expect(texts()).toEqual(['메시지 11']);
  });

  it('소유자가 보는 TEXT의 버튼 이름과 확인 문구는 그대로다', async () => {
    await open({ auth: memberAuth(9) }, history);
    press('나의 채팅 삭제');
    expect(screen.getByRole('group', { name: '이 채팅을 삭제할까요? 되돌릴 수 없습니다.' })).toBeInTheDocument();
    expect(screen.queryByText(CONFIRM)).toBeNull();
  });
});

// FE-D223 (3): 같은 문구의 후원이 목록에 보여도 내 채팅의 전송 성공이 아니다
describe('같은 문구의 후원과 전송 결과 (FE-D223)', () => {
  const donation = (messageId: number) => donationMessage(messageId, { senderNickname: '나', content: '응원' });

  it('실시간 후원으로는 전송을 끝내지 않고, 내 TEXT가 돌아와야 끝낸다', async () => {
    await open();
    await send('응원');
    await chat.live(11, donation(11));
    expect(texts()).toEqual(['메시지 9', '메시지 10', '응원']);
    expect(input()).toHaveValue('응원');
    expect(button(T.sending)).toBeInTheDocument();
    await echo(12, '응원');
    expect(input()).toHaveValue('');
  });

  it('결과 확인 조회에 후원만 있으면 성공으로 보지 않고 다시 보내기를 보인다', async () => {
    await open();
    await send('응원');
    await wait(SEND_RESULT_WAIT_MS);
    await chat.calls[1]!.resolve({ ...historyPage([]), items: [donation(11), chatMessage(10)] });
    expect(input()).toHaveValue('응원');
    expect(button(T.resend)).toBeInTheDocument();
  });
});

describe('메시지 삭제 (FE-D160)', () => {
  const deleteButtons = () => screen.queryAllByRole('button', { name: /의 채팅 삭제$/ });
  const mixed = { ...historyPage([]), items: [chatMessage(12, { senderId: 4, senderNickname: '남' }), chatMessage(11, { senderNickname: '나' })] };
  const problem = (status: number, code: string) => new ApiError({ kind: 'http', status, problem: { code, fieldErrors: [] } });

  it('작성자는 자기 메시지, 방송 소유자는 모든 메시지의 삭제 버튼을 본다', async () => {
    await open(undefined, mixed);
    expect(deleteButtons().map((b) => b.getAttribute('aria-label'))).toEqual([T.deleteLabel('나')]);
    view.unmount();
    await open({ auth: memberAuth(9) }, mixed);
    expect(deleteButtons()).toHaveLength(2);
  });

  it('확인을 받아야 지우고, 취소하면 요청하지 않으며 포커스가 삭제 버튼으로 돌아온다', async () => {
    await open(undefined, mixed);
    fireEvent.click(deleteButtons()[0]!);
    expect(screen.getByText(T.deleteConfirm)).toBeInTheDocument();
    expect(button(T.deleteCancel)).toHaveFocus();
    press(T.deleteCancel);
    expect(chat.deletes).toHaveLength(0);
    expect(deleteButtons()[0]).toHaveFocus();
  });

  it('삭제를 확정해도 포커스가 삭제 버튼 자리에 남는다', async () => {
    await open(undefined, mixed);
    await confirmDelete();
    expect(button(T.deleting)).toHaveFocus();
  });

  it('인증이 복원돼 삭제 버튼이 새로 보여도 포커스를 가져가지 않는다', async () => {
    await open(undefined, mixed);
    const restored = chat.auth.state;
    chat.auth.state = { status: 'unauthenticated', epoch: 2, reason: 'sessionLost' };
    await rerender();
    expect(deleteButtons()).toHaveLength(0);
    (document.activeElement as HTMLElement).blur();
    expect(document.body).toHaveFocus();
    chat.auth.state = { ...restored, epoch: 3 };
    await rerender();
    expect(deleteButtons()).toHaveLength(1);
    expect(document.body).toHaveFocus();
  });

  async function confirmDelete() {
    fireEvent.click(deleteButtons()[0]!);
    press(T.delete);
    await act(async () => {});
  }

  it('회원이나 인증 세대가 바뀌면 이전 회원의 삭제 확인과 실패 안내를 남기지 않는다', async () => {
    await open({ auth: memberAuth(9) }, mixed);
    await confirmDelete();
    await chat.deletes[0]!.reject(problem(500, 'X'));
    expect(notices()).toContain(T.deleteFailed);
    fireEvent.click(deleteButtons()[0]!);
    expect(screen.getByText(T.deleteConfirm)).toBeInTheDocument();
    chat.auth.state = { ...memberAuth(9), epoch: memberAuth(9).epoch + 1 };
    await rerender();
    expect(screen.queryByText(T.deleteConfirm)).toBeNull();
    expect(notices()).not.toContain(T.deleteFailed);
    expect(deleteButtons()).toHaveLength(2);
  });

  it('인증 전환으로 취소된 이전 회원의 삭제 응답은 새 회원의 확인 상태와 안내를 바꾸지 않는다', async () => {
    await open({ auth: memberAuth(9) }, mixed);
    await confirmDelete();
    chat.auth.state = memberAuth(3, 2);
    await rerender();
    fireEvent.click(deleteButtons()[0]!);
    await chat.deletes[0]!.reject(new ApiError({ kind: 'canceled' }));
    expect(screen.getByText(T.deleteConfirm)).toBeInTheDocument();
    expect(notices()).not.toContain(T.deleteFailed);
    expect(texts()).toHaveLength(2);
  });

  it('성공하면 목록에서 없애고 늦은 메시지로 다시 보이지 않는다', async () => {
    await open(undefined, mixed);
    await confirmDelete();
    expect(chat.deletes.map((d) => d.path)).toEqual(['/v1/broadcasts/7/chats/11']);
    expect(texts()).toHaveLength(2);
    fireEvent.click(button(T.deleting)!);
    expect(chat.deletes).toHaveLength(1);
    await chat.deletes[0]!.resolve();
    expect(texts()).toEqual(['메시지 12']);
    await chat.deleted(11);
    await echo(11, '메시지 11');
    expect(texts()).toEqual(['메시지 12']);
    expect(screen.getByRole('log')).toHaveFocus();
  });

  it('삭제 알림이 REST 응답보다 먼저 와도 결과가 같고, 그 뒤의 실패는 안내하지 않는다', async () => {
    await open(undefined, mixed);
    await confirmDelete();
    await chat.deleted(11);
    expect(texts()).toEqual(['메시지 12']);
    await chat.deletes[0]!.reject(problem(500, 'COMMON_INTERNAL_ERROR'));
    expect(texts()).toEqual(['메시지 12']);
    expect(notices()).not.toContain(T.deleteFailed);
  });

  it.each([
    [problem(403, 'AUTH_ACCESS_DENIED'), T.deleteForbidden],
    [problem(403, 'AUTH_CSRF_INVALID'), T.deleteFailed],
    [problem(404, 'BROADCAST_NOT_FOUND'), T.deleteNoBroadcast],
    [problem(500, 'COMMON_INTERNAL_ERROR'), T.deleteFailed],
    [new ApiError({ kind: 'timeout' }), T.deleteFailed],
    [new ApiError({ kind: 'session-renewed' }), T.deleteAgain],
  ])('실패하면 메시지를 유지하고 안내한다(%#)', async (error, text) => {
    await open(undefined, mixed);
    await confirmDelete();
    await chat.deletes[0]!.reject(error);
    expect(texts()).toHaveLength(2);
    expect(notices()).toContain(text);
    expect(deleteButtons()).toHaveLength(1);
  });

  it('거른 뒤 표시할 메시지가 0건이어도 이전 기록을 이어서 조회한다', async () => {
    chat = createChatHarness({ auth: memberAuth() });
    view = render(panel(), { wrapper: (p) => chat.wrapper(p) });
    await act(() => vi.advanceTimersByTimeAsync(0));
    await chat.connect();
    await chat.deleted(10);
    await chat.calls[0]!.resolve(historyPage([10], true));
    expect(texts()).toEqual([]);
    expect(screen.queryByText(T.empty)).toBeNull();
    press(T.older);
    expect(chat.calls[1]!.before).toBe(10);
  });
});
