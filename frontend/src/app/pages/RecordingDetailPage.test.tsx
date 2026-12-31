import { StrictMode } from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { unavailableAuthAdapter } from '../../features/auth/unavailableAuthAdapter';
import { server } from '../../test/msw/server';
import { problem, recording } from '../../test/recordingFixtures';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T130: 다시보기 상세와 플레이어(FE-D247~FE-D250). URL 교체·복구 규칙은 replayPlayback.test.ts가 확인하고 여기서는 화면 연결을 본다.
const SIGNED = 'https://storage.test/yhs-replay/a.mp4?X-Amz-Signature=secret';
let playbackCalls: string[];

function onPlayback(resolver: (n: number, id: string) => Response) {
  playbackCalls = [];
  server.use(
    http.get('*/api/v1/recordings/:id/playback', ({ params }) => {
      playbackCalls.push(String(params.id));
      return resolver(playbackCalls.length, String(params.id));
    }),
  );
}
const signed = (url = SIGNED) => HttpResponse.json({ url, expiresAt: new Date(Date.now() + 3_600_000).toISOString() });

function open(path: string) {
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(<AppProviders router={router} adapter={unavailableAuthAdapter} client={apiClient} />);
  return { router, user: userEvent.setup({ advanceTimers: vi.advanceTimersByTime }) };
}
const video = () => screen.findByLabelText<HTMLVideoElement>('다시보기 영상');
/** jsdom의 영상에 재생 위치를 넣고 알린다. */
function play(element: HTMLVideoElement, seconds: number, type = 'timeupdate') {
  Object.defineProperties(element, { readyState: { value: 4, configurable: true }, currentTime: { value: seconds, configurable: true, writable: true } });
  fireEvent(element, new Event(type));
}
const button = (name: string) => screen.getByRole('button', { name });

beforeEach(() => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  // jsdom에는 미디어 재생이 없다
  for (const method of ['load', 'pause'] as const) vi.spyOn(HTMLMediaElement.prototype, method).mockImplementation(() => {});
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue();
  server.use(http.get('*/api/v1/recordings/:id', ({ params }) => HttpResponse.json({ ...recording(Number(params.id), { partial: params.id === '2' }), timeline: [] })));
});
afterEach(() => vi.useRealTimers());

describe('다시보기 상세', () => {
  it('정보와 기본 컨트롤이 있는 영상을 보이고 자동으로 재생하지 않는다', async () => {
    onPlayback(() => signed());
    open('/recordings/2');
    const element = await video();
    await waitFor(() => expect(element).toHaveAttribute('src', SIGNED));
    expect(element).toHaveAttribute('controls');
    expect(element).not.toHaveAttribute('autoplay');
    expect(screen.getByRole('heading', { name: '지난 방송 2' })).toBeInTheDocument();
    expect(screen.getByText('일부만 녹화됨')).toBeInTheDocument();
    expect(screen.getByText('1:01:05', { exact: false })).toBeInTheDocument();
    expect(HTMLMediaElement.prototype.play).not.toHaveBeenCalled();
  });

  it('배속을 고르면 영상에 적용하고, 브라우저 메뉴로 바꾼 배속도 표시한다', async () => {
    onPlayback(() => signed());
    const { user } = open('/recordings/1');
    const element = await video();
    const rate = screen.getByLabelText<HTMLSelectElement>('재생 속도');
    await user.selectOptions(rate, '1.5');
    expect(element.playbackRate).toBe(1.5);
    element.playbackRate = 0.25;
    fireEvent(element, new Event('ratechange'));
    expect(rate).toHaveDisplayValue('0.25배');
  });

  it('영상을 불러오지 못하면 대기 시간이 지난 뒤 다시 시도할 수 있다', async () => {
    onPlayback((n) => (n === 1 ? problem(503, 'RECORDING_STORAGE_UNAVAILABLE', { 'Retry-After': '60' }) : signed()));
    const { user } = open('/recordings/1');
    expect(await screen.findByRole('alert')).toHaveTextContent('영상을 불러오지 못했습니다.');
    expect(button('다시 시도')).toHaveAttribute('aria-disabled', 'true');
    await user.click(button('다시 시도'));
    expect(playbackCalls).toHaveLength(1);
    await act(() => vi.advanceTimersByTimeAsync(60_000));
    expect(button('다시 시도')).toHaveAttribute('aria-disabled', 'false');
    await user.click(button('다시 시도'));
    const element = await video();
    await waitFor(() => expect(element).toHaveAttribute('src', SIGNED));
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('재생 URL이 404면 볼 수 없다고 알리고 영상과 다시 시도를 두지 않는다', async () => {
    onPlayback(() => problem(404, 'RECORDING_FILE_NOT_FOUND'));
    open('/recordings/1');
    expect(await screen.findByRole('alert')).toHaveTextContent('볼 수 없는 다시보기입니다.');
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull();
    expect(screen.queryByLabelText('재생 속도')).toBeNull();
  });

  it('다른 다시보기로 옮기면 이전 영상의 요청과 주소를 남기지 않는다', async () => {
    onPlayback((_n, id) => signed(`https://storage.test/${id}.mp4`));
    const { router } = open('/recordings/1');
    const first = await video();
    await waitFor(() => expect(first).toHaveAttribute('src', 'https://storage.test/1.mp4'));
    await act(() => router.navigate('/recordings/3'));
    await screen.findByRole('heading', { name: '지난 방송 3' });
    const second = await video();
    await waitFor(() => expect(second).toHaveAttribute('src', 'https://storage.test/3.mp4'));
    expect(second).not.toBe(first);
    expect(first).not.toHaveAttribute('src');
  });

  it('StrictMode에서 두 번 마운트돼도 영상은 하나의 URL로 준비된다', async () => {
    onPlayback((n) => signed(`https://storage.test/${n}.mp4`));
    const router = createMemoryRouter(appRoutes, { initialEntries: ['/recordings/1'] });
    render(
      <StrictMode>
        <AppProviders router={router} adapter={unavailableAuthAdapter} client={apiClient} />
      </StrictMode>,
    );
    const element = await video();
    await waitFor(() => expect(element).toHaveAttribute('src'));
    expect(screen.queryByRole('alert')).toBeNull();
  });

  // FE-T132: 화면이 영상과 채팅을 잇는다(FE-D253 (4)). 서로의 실패는 옮지 않는다.
  describe('Chat Replay', () => {
    const chats = [
      [1, '2026-12-30T01:00:03Z'],
      [2, '2026-12-30T01:00:40Z'],
      [3, '2026-12-30T01:01:05Z'],
    ].map(([messageId, createdAt]) => ({ messageId, broadcastId: 101, senderId: 3, senderNickname: '시청자', messageType: 'TEXT', content: `채팅 ${messageId}`, donationAmount: null, createdAt }));
    const timeline = [
      { videoStartMs: 0, videoEndMs: 20_000, startedAt: '2026-12-30T01:00:02Z' },
      { videoStartMs: 20_000, videoEndMs: 3_665_000, startedAt: '2026-12-30T01:01:00Z' },
    ];
    const detail = (over: Record<string, unknown> = {}) => server.use(http.get('*/api/v1/recordings/1', () => HttpResponse.json({ ...recording(1), timeline, ...over })));
    const messages = () => screen.queryAllByRole('listitem').map((li) => li.textContent);

    it('재생하면 그 위치의 채팅이 나오고, 탐색하면 비운다', async () => {
      detail();
      onPlayback(() => signed());
      server.use(http.get('*/api/v1/broadcasts/101/chats', () => HttpResponse.json({ items: chats, nextCursor: null, hasNext: false })));
      open('/recordings/1');
      const element = await video();
      await waitFor(() => expect(element).toHaveAttribute('src', SIGNED));
      await screen.findByText('재생하면 채팅이 나타납니다.');
      play(element, 0, 'loadeddata');
      play(element, 1);
      expect(messages()).toEqual(['시청자채팅 10:01']);
      play(element, 20);
      expect(messages()).toEqual(['시청자채팅 10:01', '시청자채팅 20:20']);
      play(element, 25, 'seeking');
      expect(messages()).toEqual(['시청자채팅 30:25']);
    });

    it('방송 시작 전에 저장된 채팅도 처음 조회에 넣어 0초에 보인다', async () => {
      detail();
      onPlayback(() => signed());
      const early = { ...chats[0], messageId: 1, content: '시작 전', createdAt: '2026-12-30T00:59:00Z' };
      const all = [early, ...chats.map((chat) => ({ ...chat, messageId: Number(chat.messageId) + 1 }))];
      server.use(
        http.get('*/api/v1/broadcasts/101/chats', ({ request }) => {
          const { searchParams } = new URL(request.url);
          const from = searchParams.get('from');
          const items = from === null ? all.filter((chat) => chat.messageId > Number(searchParams.get('after'))) : all.filter((chat) => String(chat.createdAt) >= from);
          return HttpResponse.json({ items, nextCursor: null, hasNext: false });
        }),
      );
      open('/recordings/1');
      expect(await screen.findByText('시작 전')).toBeInTheDocument();
      expect(messages()).toEqual(['시청자시작 전0:00']);
    });

    it('타임라인만 쓸 수 없으면 영상은 그대로 재생하고 채팅은 조회하지 않고 안내한다', async () => {
      detail({ timeline: [{ videoStartMs: 0 }] });
      onPlayback(() => signed());
      let calls = 0;
      server.use(http.get('*/api/v1/broadcasts/101/chats', () => ((calls += 1), HttpResponse.json({ items: [], nextCursor: null, hasNext: false }))));
      open('/recordings/1');
      const element = await video();
      await waitFor(() => expect(element).toHaveAttribute('src', SIGNED));
      expect(screen.getByText('채팅을 영상에 맞출 수 없어 보여 드리지 못합니다.')).toBeInTheDocument();
      expect(screen.queryByRole('alert')).toBeNull();
      expect(calls).toBe(0);
    });

    it('채팅 조회가 실패해도 영상의 주소와 상태는 그대로다', async () => {
      detail();
      onPlayback(() => signed());
      server.use(http.get('*/api/v1/broadcasts/101/chats', () => problem(400, 'COMMON_INVALID_INPUT')));
      open('/recordings/1');
      const element = await video();
      expect(await screen.findByRole('button', { name: '채팅 다시 시도' })).toBeInTheDocument();
      await waitFor(() => expect(element).toHaveAttribute('src', SIGNED));
      play(element, 5);
      expect(screen.queryByRole('alert')).toBeNull();
      expect(playbackCalls).toHaveLength(1);
    });
  });

  it('서명 URL을 저장소·콘솔에 남기지 않는다', async () => {
    const logs = (['log', 'info', 'warn', 'error', 'debug'] as const).map((name) => vi.spyOn(console, name).mockImplementation(() => {}));
    onPlayback(() => signed());
    open('/recordings/1');
    const element = await video();
    await waitFor(() => expect(element).toHaveAttribute('src', SIGNED));
    act(() => {
      Object.defineProperty(element, 'error', { value: { code: 2 }, configurable: true });
      fireEvent.error(element);
    });
    expect(JSON.stringify([{ ...localStorage }, { ...sessionStorage }])).not.toContain('X-Amz-Signature');
    expect(JSON.stringify(logs.map((log) => log.mock.calls))).not.toContain('X-Amz-Signature');
  });

  it.each(['/recordings/9', '/recordings/abc'])('없는 다시보기는 찾을 수 없음을 보인다: %s', async (path) => {
    server.use(http.get('*/api/v1/recordings/9', () => problem(404, 'RECORDING_NOT_FOUND')));
    open(path);
    expect(await screen.findByRole('alert')).toHaveTextContent('볼 수 없는 다시보기입니다.');
    expect(screen.queryByLabelText('다시보기 영상')).toBeNull();
  });

  it('상세 조회가 실패하면 다시 시도할 수 있다', async () => {
    let broken = true;
    server.use(http.get('*/api/v1/recordings/1', () => (broken ? problem(500, 'COMMON_INTERNAL_ERROR') : HttpResponse.json({ ...recording(1), timeline: [] }))));
    onPlayback(() => signed());
    const { user } = open('/recordings/1');
    expect(await screen.findByRole('alert')).toHaveTextContent('다시보기를 불러오지 못했습니다.');
    broken = false;
    await user.click(button('다시 시도'));
    expect(await screen.findByRole('heading', { name: '지난 방송 1' })).toBeInTheDocument();
  });

  it('앞자리 0이 있는 주소는 표준 주소로 바꾼다', async () => {
    onPlayback(() => signed());
    const { router } = open('/recordings/001');
    await screen.findByRole('heading', { name: '지난 방송 1' });
    expect(router.state.location.pathname).toBe('/recordings/1');
  });
});
