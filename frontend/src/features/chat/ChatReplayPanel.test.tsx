import { createRef } from 'react';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { server } from '../../test/msw/server';
import type { ChatReplayAxis } from './chatReplay';
import { ChatReplayPanel, type ChatReplayHandle } from './ChatReplayPanel';

// FE-T132: Chat Replay 화면(FE-D253, FE-D256 (6)). 조회·보관·재시도 규칙은 chatReplay.test.ts가 확인한다.
// jsdom은 배치를 계산하지 않으므로 줄 높이 20px·보이는 높이 100px을 흉내 낸다.
const LINE = 20;
const VIEW = 100;
const T0 = Date.UTC(2026, 11, 30, 1, 0, 0);
const DAY = 86_400_000;
const axis: ChatReplayAxis = { endAt: T0 + 7_200_000, positionOf: (instant) => Math.max(0, instant - T0), instantFrom: (position) => T0 + position };
const chat = (messageId: number, seconds: number, over: Record<string, unknown> = {}) => ({
  messageId,
  broadcastId: 10,
  senderId: 3,
  senderNickname: '시청자',
  messageType: 'TEXT',
  content: `채팅 ${messageId}`,
  donationAmount: null,
  createdAt: new Date(T0 + seconds * 1000).toISOString(),
  ...over,
});

const log = () => screen.getByRole('log');
const lines = () => within(log()).queryAllByRole('listitem');
const statusText = () => screen.getByRole('status').textContent;
let handle: ReturnType<typeof createRef<ChatReplayHandle>>;

async function open(items: unknown[], props: { axis?: ChatReplayAxis | null } = {}) {
  server.use(http.get('*/api/v1/broadcasts/10/chats', () => HttpResponse.json({ items, nextCursor: null, hasNext: false })));
  handle = createRef();
  render(<ChatReplayPanel ref={handle} client={createApiClient()} broadcastId={10} broadcastStartedAt={T0} axis={axis} formatPosition={(ms) => `${ms / 1000}초`} {...props} />);
  await act(() => vi.advanceTimersByTimeAsync(50));
}
const move = (seconds: number, seek = false) => act(() => handle.current!.follow({ seconds, rate: 1, seek }));
function scrollTo(top: number) {
  log().scrollTop = top;
  fireEvent.scroll(log());
}

beforeEach(() => {
  vi.useFakeTimers({ now: T0 + DAY });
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
});

describe('Chat Replay 화면', () => {
  it('재생 위치까지의 채팅을 영상 위치와 함께 보이고 입력·삭제·접속자 수는 두지 않는다', async () => {
    await open([chat(1, 1), chat(2, 5, { senderId: null, messageType: 'DONATION', donationAmount: 5000, content: '<b>응원</b>' }), chat(3, 9)]);
    expect(lines()).toHaveLength(0);
    move(5);
    expect(lines().map((li) => li.textContent)).toEqual(['시청자채팅 11초', '후원 시청자 5,000원 <b>응원</b> 5초']);
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(screen.queryByRole('button')).toBeNull();
    expect(screen.queryByText(/접속/)).toBeNull();
    expect(log()).toHaveAttribute('aria-live', 'off');
  });

  it('맨 아래를 볼 때만 새 채팅을 따라가고, 위를 읽는 중에 탐색하면 다시 따라간다', async () => {
    await open(Array.from({ length: 60 }, (_, i) => chat(i + 1, i)));
    move(19);
    expect(log().scrollTop).toBe(20 * LINE);
    scrollTo(100);
    move(29);
    expect(log().scrollTop).toBe(100);
    scrollTo(30 * LINE - VIEW);
    move(39);
    expect(log().scrollTop).toBe(40 * LINE);
    scrollTo(0);
    move(10, true);
    move(30);
    expect(log().scrollTop).toBe(21 * LINE);
  });

  it('위를 읽는 중에 오래된 채팅이 제거돼도 보던 줄을 지키고, 그 줄도 제거되면 남은 첫 줄을 보인다', async () => {
    await open(Array.from({ length: 900 }, (_, i) => chat(i + 1, i / 10)));
    move(49.9);
    scrollTo(200 * LINE);
    move(59.9);
    expect(log().scrollTop).toBe(100 * LINE);
    move(79.9);
    expect(log().scrollTop).toBe(0);
  });

  it.each([
    ['보일 채팅이 하나도 없음', [], 0, '영상과 함께 볼 채팅이 없습니다.'],
    ['뒤에 채팅이 있음', [chat(1, 30)], 0, '재생하면 채팅이 나타납니다.'],
    ['뒤에 채팅이 없음', [chat(1, 1)], 60, '이 위치 뒤에는 채팅이 없습니다.'],
  ])('빈 화면의 뜻을 구분한다: %s', async (_name, items, seconds, text) => {
    await open(items);
    if (seconds > 0) move(seconds, true);
    expect(log()).toHaveTextContent(text);
    expect(statusText()).toBe('');
  });

  it('방송 시작부터 30일이 지났을 때만 만료 가능성을 알린다', async () => {
    vi.setSystemTime(T0 + 30 * DAY - 1_000);
    await open([]);
    expect(screen.queryByText(/30일/)).toBeNull();
  });

  it('30일이 지났으면 채팅이 없어도 만료 가능성을 함께 알린다', async () => {
    vi.setSystemTime(T0 + 30 * DAY);
    await open([]);
    expect(screen.getByText('채팅은 30일 동안 보관합니다. 오래된 채팅은 보이지 않을 수 있습니다.')).toBeInTheDocument();
  });

  it('실패하면 버튼을 보이고, 서버가 요청한 시간이 지나야 누를 수 있다', async () => {
    let calls = 0;
    await open([]);
    server.use(
      http.get('*/api/v1/broadcasts/11/chats', () => {
        calls += 1;
        return calls === 1
          ? HttpResponse.json({ status: 503, code: 'CHAT_HISTORY_BUSY' }, { status: 503, headers: { 'Content-Type': 'application/problem+json', 'Retry-After': '60' } })
          : HttpResponse.json({ items: [{ ...chat(1, 0), broadcastId: 11 }], nextCursor: null, hasNext: false });
      }),
    );
    const panel = createRef<ChatReplayHandle>();
    render(<ChatReplayPanel ref={panel} client={createApiClient()} broadcastId={11} broadcastStartedAt={T0} axis={axis} formatPosition={String} />);
    await act(() => vi.advanceTimersByTimeAsync(50));
    const button = screen.getByRole('button', { name: '채팅 다시 시도' });
    expect(button).toHaveAttribute('aria-disabled', 'true');
    fireEvent.click(button);
    expect(calls).toBe(1);
    await act(() => vi.advanceTimersByTimeAsync(60_000));
    expect(button).toHaveAttribute('aria-disabled', 'false');
    // 재생이 이어져도 같은 버튼이라 키보드 포커스를 잃지 않는다
    button.focus();
    act(() => panel.current!.follow({ seconds: 1, rate: 1, seek: false }));
    expect(button).toHaveFocus();
    fireEvent.click(button);
    await act(() => vi.advanceTimersByTimeAsync(50));
    expect(calls).toBe(2);
    expect(screen.queryByRole('button', { name: '채팅 다시 시도' })).toBeNull();
    expect(screen.getByText('채팅 1')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('방송을 찾을 수 없으면 버튼 없이 안내만 한다', async () => {
    server.use(http.get('*/api/v1/broadcasts/12/chats', () => HttpResponse.json({ status: 404, code: 'BROADCAST_NOT_FOUND' }, { status: 404, headers: { 'Content-Type': 'application/problem+json' } })));
    render(<ChatReplayPanel client={createApiClient()} broadcastId={12} broadcastStartedAt={T0} axis={axis} formatPosition={String} />);
    await act(() => vi.advanceTimersByTimeAsync(50));
    expect(statusText()).toBe('방송을 찾을 수 없어 채팅을 볼 수 없습니다.');
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('영상에 맞출 수 없으면 조회하지 않고 안내한다', async () => {
    await open([chat(1, 0)], { axis: null });
    move(5);
    expect(statusText()).toBe('채팅을 영상에 맞출 수 없어 보여 드리지 못합니다.');
    expect(screen.queryByText('채팅 1')).toBeNull();
  });
});
