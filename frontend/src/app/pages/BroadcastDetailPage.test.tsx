import { StrictMode } from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AuthAdapter } from '../../features/auth/authAdapter';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { safeRedirect } from '../../features/auth/safeRedirect';
import { unavailableAuthAdapter } from '../../features/auth/unavailableAuthAdapter';
import { BROADCAST_DETAIL_TEXT } from '../../features/broadcast/broadcastText';
import { ReconnectCountdown } from '../../features/broadcast/ReconnectCountdown';
import { DETAIL_POLL_MS } from '../../features/broadcast/useBroadcastDetail';
import { startPlayback, type MediaConnectionState, type PlaybackOptions, type SessionCleanup } from '../../features/streaming/mediaConnection';
import { CHAT_TEXT } from '../../features/chat/chatText';
import { SPREAD_MS } from '../../features/chat/useChatLog';
import { COMMENT_TEXT } from '../../features/comment/commentText';
import { publishDonationCompleted } from '../../features/donation/donationSignal';
import { DONATION_TEXT } from '../../features/donation/donationText';
import { VIEWER_TEXT, WATCH_TEXT } from '../../features/streaming/watchText';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { chatMessage } from '../../test/chatHarness';
import { FakeWebSocket, stompFrame } from '../../test/fakeStompSocket';
import { server } from '../../test/msw/server';
import { ownerStatus, problem, recording, recordingPage } from '../../test/recordingFixtures';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T087~FE-T092: 공개 방송 상세(FE-D101~FE-D104). 실제 라우터·공통 Client로 띄우고 Backend 응답은 MSW로 재현한다.
// 시각·polling·카운트다운은 가짜 타이머(Date 포함)로 움직인다. 요청 수와 동시 요청 수로 중첩 여부를 본다.

const DETAIL = '*/api/v1/broadcasts/:id';
const LIST = '*/api/v1/broadcasts';
const ME = '*/api/v1/members/me';
const COMMENTS = '*/api/v1/broadcasts/:id/comments';
const DONATIONS = '*/api/v1/broadcasts/:id/donations';
const RECORDINGS = '*/api/v1/broadcasts/:id/recordings';
const DONATION_SUMMARY = '*/api/v1/broadcasts/:id/donations/summary';
const REFRESH = '*/api/v1/auth/refresh';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const T = BROADCAST_DETAIL_TEXT;
const W = WATCH_TEXT;

// 시청 연결(WebRTC)은 jsdom에 없어 가짜로 바꾼다. 연결 자체는 mediaConnection.test.ts가 검증한다.
vi.mock('../../features/streaming/mediaConnection', async (original) => ({ ...(await original<object>()), startPlayback: vi.fn() }));
const start = vi.mocked(startPlayback);

const at = (time: string) => `2026-12-04T${time}Z`;
const body = (id: number, over: Record<string, unknown> = {}) => ({
  id,
  ownerId: 100 + id,
  ownerNickname: `방송자${id}`,
  title: `방송 ${id}`,
  description: `설명 ${id}`,
  status: 'READY',
  startedAt: null,
  interruptedAt: null,
  reconnectDeadlineAt: null,
  endedAt: null,
  createdAt: at('09:00:00'),
  ...over,
});
const live = { status: 'LIVE', startedAt: at('10:00:00') };
const interrupted = (deadline: string) => ({ ...live, status: 'INTERRUPTED', interruptedAt: at('10:05:00'), reconnectDeadlineAt: at(deadline) });
const ended = { ...live, status: 'ENDED', endedAt: at('11:00:00') };
const notFound = () => HttpResponse.json({ status: 404, code: 'BROADCAST_NOT_FOUND' }, { status: 404, headers: PROBLEM });
const serverError = () => HttpResponse.json({ status: 500, code: 'COMMON_INTERNAL_ERROR' }, { status: 500, headers: PROBLEM });

let calls: string[] = [];
/** 상세 요청마다 공통 Client가 넘긴 signal(요청 순서대로). 화면 정리 때 요청이 실제로 취소됐는지 본다. */
let signals: AbortSignal[] = [];
let active = 0;
let maxActive = 0;
/** 재생 정보 요청(방송 ID)과 시청 연결의 close. */
let playbackCalls: string[] = [];
/** 시청자 수 요청(방송 ID). */
let viewerCalls: string[] = [];
/** 채팅 기록 요청(방송 ID). */
let chatCalls: string[] = [];
/** 댓글 목록 요청(방송 ID와 0부터의 페이지). */
let commentCalls: string[] = [];
let closes: ReturnType<typeof vi.fn<() => Promise<SessionCleanup>>>[] = [];
const play = vi.fn<() => Promise<void>>();

/** 상세 요청을 기록하고 resolver의 응답을 돌려준다. n은 1부터 센 요청 순서다. 응답이 끝날 때까지 동시 요청 수에 넣는다. */
function onDetail(resolver: (n: number, id: string) => Response | Promise<Response>) {
  server.use(
    http.get(DETAIL, async ({ params, request }) => {
      calls.push(String(params.id));
      signals.push(request.signal);
      active += 1;
      maxActive = Math.max(maxActive, active);
      try {
        return await resolver(calls.length, String(params.id));
      } finally {
        active -= 1;
      }
    }),
  );
}

function deferred() {
  let resolve!: (response: Response) => void;
  const promise = new Promise<Response>((r) => (resolve = r));
  return { promise, resolve };
}

function renderApp(path: string, adapter: AuthAdapter<unknown> = unavailableAuthAdapter, initialState?: unknown) {
  const router = createMemoryRouter(appRoutes, { initialEntries: [{ pathname: path.split('?')[0] ?? path, search: path.includes('?') ? `?${path.split('?')[1]}` : '', state: initialState }] });
  render(<AppProviders router={router} adapter={adapter} client={apiClient} />);
  return { router, user: userEvent.setup({ advanceTimers: vi.advanceTimersByTime }) };
}

const location = (router: ReturnType<typeof createMemoryRouter>) => router.state.location.pathname + router.state.location.search;
/** 가짜 시계를 ms만큼 움직이고 그 사이 응답·렌더를 반영한다. */
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
/** 진행 중인 응답을 다 받아 반영할 때까지 기다린다. */
const settle = () => advance(0);

/**
 * 진행 중이던 상세 요청이 끝나 화면에 반영될 때까지 기다린다(고정 시간 대기 대신 화면 신호). 끝나면 새로고침 버튼이 다시 눌리거나
 * 찾을 수 없음 화면이 된다. 응답 처리 시점이 가짜 시계 이동 뒤로 밀리면 "5초 뒤 다음 조회" 기준점이 흔들리므로 이 신호 뒤에 시계를 움직인다.
 */
async function untilIdle() {
  await waitFor(() => {
    const refresh = screen.queryByRole('button', { name: T.refresh });
    expect(refresh === null ? screen.queryByText(T.notFound) : refresh.getAttribute('aria-disabled')).not.toBe(refresh === null ? null : 'true');
  });
}

/** 상주 status 영역 가운데 상태 변경 안내(R3)를 담은 것. */
const statusNotices = () => screen.queryAllByRole('status').filter((el) => el.textContent?.startsWith(T.statusChanged('')));

function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => state });
  act(() => {
    document.dispatchEvent(new Event('visibilitychange'));
  });
}

beforeEach(() => {
  calls = [];
  signals = [];
  active = 0;
  maxActive = 0;
  playbackCalls = [];
  viewerCalls = [];
  chatCalls = [];
  commentCalls = [];
  closes = [];
  // 채팅 연결(FE-D142)은 가짜 소켓으로 바꾼다. 채팅을 다루지 않는 테스트에서는 열리지 않은 채로 둔다
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
  document.cookie = 'XSRF-TOKEN=test-token; path=/';
  play.mockReset().mockResolvedValue(undefined);
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockImplementation(play);
  start.mockReset().mockImplementation(() => {
    const close = vi.fn<() => Promise<SessionCleanup>>(() => Promise.resolve('deleted'));
    closes.push(close);
    return { stream: {} as MediaStream, close };
  });
  server.use(
    http.get('*/api/v1/broadcasts/:id/stream', ({ params }) => {
      playbackCalls.push(String(params.id));
      return HttpResponse.json({ broadcastId: Number(params.id), status: 'LIVE', playbackUrl: 'http://localhost/live/x/whep' });
    }),
    // 시청자 수(FE-T102)는 기본으로 3을 준다. 시청자 수를 다루는 테스트는 onViewers로 바꾼다
    http.get('*/api/v1/broadcasts/:id/viewers', ({ params }) => {
      viewerCalls.push(String(params.id));
      return HttpResponse.json({ broadcastId: Number(params.id), viewerCount: 3 });
    }),
    // 채팅 접속자 수(FE-T108)는 기본으로 2를 준다
    http.get('*/api/v1/broadcasts/:id/chats/connections', ({ params }) => HttpResponse.json({ broadcastId: Number(params.id), connectionCount: 2 })),
    http.get('*/api/v1/broadcasts/:id/chats', ({ params }) => {
      chatCalls.push(String(params.id));
      return HttpResponse.json({ items: [], nextCursor: null, hasNext: false });
    }),
    // 댓글(FE-T111)은 기본으로 없다
    http.get(COMMENTS, () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    // 후원(FE-T117)은 기본으로 없다
    http.get(DONATIONS, () => HttpResponse.json({ items: [], nextCursor: null, hasNext: false })),
    http.get(DONATION_SUMMARY, () => HttpResponse.json({ totalAmount: 0, donationCount: 0 })),
    // 다시보기(FE-T130)는 기본으로 없다
    http.get(RECORDINGS, () => HttpResponse.json(recordingPage([]))),
  );
  vi.useFakeTimers({ shouldAdvanceTime: true });
  vi.setSystemTime(new Date(at('10:06:00')));
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
  Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' });
});

describe('경로·진입·ID (FE-T087)', () => {
  it('목록 제목 링크를 키보드로 열고, 목록으로 링크는 검색 조건을 유지한 목록으로 돌아간다', async () => {
    server.use(http.get(LIST, () => HttpResponse.json({ items: [{ ...body(5, live), description: undefined }], page: 1, size: 20, totalElements: 21, totalPages: 2 })));
    onDetail(() => HttpResponse.json(body(5, live)));
    const { router, user } = renderApp('/broadcasts?keyword=a&page=2');
    const titleLink = await screen.findByRole('link', { name: '방송 5' });
    for (let i = 0; i < 20 && document.activeElement !== titleLink; i += 1) await user.tab();
    expect(titleLink).toHaveFocus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(location(router)).toBe('/broadcasts/5'));
    expect(await screen.findByRole('heading', { name: '방송 5' })).toBeInTheDocument();

    screen.getByRole('link', { name: T.backToList }).focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(location(router)).toBe('/broadcasts?keyword=a&page=2'));
  });

  it('직접 들어오면 목록으로 링크는 /broadcasts이고, 인증 초기화가 끝나지 않아도 상세를 보인다', async () => {
    const pendingAdapter: AuthAdapter<unknown> = { initialize: () => new Promise(() => undefined) };
    onDetail(() => HttpResponse.json(body(5)));
    renderApp('/broadcasts/5', pendingAdapter);
    expect(await screen.findByRole('heading', { name: '방송 5' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: T.backToList })).toHaveAttribute('href', '/broadcasts');
  });

  it.each(['abc', '0', '-1', '1.5', String(Number.MAX_SAFE_INTEGER + 1)])('/broadcasts/%s는 요청 없이 찾을 수 없음을 보인다', async (raw) => {
    onDetail(() => HttpResponse.json(body(1)));
    renderApp(`/broadcasts/${raw}`);
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: T.backToList })).toBeInTheDocument();
    await advance(10_000);
    expect(calls).toEqual([]);
  });

  it('앞자리 0은 같은 숫자로 replace 정규화한 뒤 조회한다', async () => {
    onDetail(() => HttpResponse.json(body(7)));
    const { router } = renderApp('/broadcasts/007');
    await waitFor(() => expect(location(router)).toBe('/broadcasts/7'));
    expect(router.state.historyAction).toBe('REPLACE');
    expect(await screen.findByRole('heading', { name: '방송 7' })).toBeInTheDocument();
    expect(calls).toEqual(['7']);
  });
});

describe('4가지 상태 표시 (FE-T088)', () => {
  it.each([
    ['READY', {}, T.status.READY, [at('09:00:00')]],
    ['LIVE', live, T.status.LIVE, [at('10:00:00')]],
    ['INTERRUPTED', interrupted('10:08:00'), T.status.INTERRUPTED, [at('10:00:00'), at('10:05:00'), at('10:08:00')]],
    ['ENDED', ended, T.status.ENDED, [at('10:00:00'), at('11:00:00')]],
  ])('%s는 배지 글자와 그 상태의 시각만 보이고, 시청 연결 전에는 영상이 없다', async (_, over, badge, times) => {
    onDetail(() => HttpResponse.json(body(3, over)));
    renderApp('/broadcasts/3');
    expect(await screen.findByText(badge)).toBeInTheDocument();
    expect(screen.getByText('방송자3')).toBeInTheDocument();
    expect(screen.getByText('설명 3')).toBeInTheDocument();
    const shown = [...document.body.querySelectorAll('main time')].map((el) => el.getAttribute('dateTime'));
    expect(shown).toEqual(times);
    expect(document.body.querySelector('video, audio, iframe')).toBeNull();
  });

  it('polling 응답으로 상태가 바뀔 때만 상주 status로 안내하고, 첫 조회와 같은 상태 응답은 안내하지 않는다', async () => {
    const sequence = [interrupted('10:08:00'), interrupted('10:08:00'), live, live];
    onDetail((n) => HttpResponse.json(body(1, sequence[Math.min(n, 4) - 1])));
    renderApp('/broadcasts/1');
    await screen.findByText(T.status.INTERRUPTED);
    const announced = () => screen.queryAllByRole('status').filter((el) => el.textContent === T.statusChanged(T.status.LIVE));
    expect(statusNotices()).toHaveLength(0);
    await advance(5_000);
    await untilIdle();
    expect(statusNotices()).toHaveLength(0);
    await advance(5_000);
    await untilIdle();
    expect(announced()).toHaveLength(1);
    const region = announced()[0];
    const mutations: MutationRecord[] = [];
    const observer = new MutationObserver((records) => mutations.push(...records));
    observer.observe(region!, { childList: true, characterData: true, subtree: true });
    await advance(5_000);
    await untilIdle();
    observer.disconnect();
    expect(calls).toHaveLength(4);
    expect(announced()).toEqual([region]);
    expect(mutations).toHaveLength(0); // 같은 상태면 문구 DOM을 건드리지 않아 다시 낭독하지 않는다
  });

  it('상태 변경 안내는 404가 오면 지운다', async () => {
    onDetail((n) => (n === 1 ? HttpResponse.json(body(1, interrupted('10:08:00'))) : n === 2 ? HttpResponse.json(body(1, live)) : notFound()));
    renderApp('/broadcasts/1');
    await screen.findByText(T.status.INTERRUPTED);
    await advance(5_000);
    await untilIdle();
    expect(statusNotices()).toHaveLength(1);
    await advance(5_000); // 3번째 응답 404
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(statusNotices()).toHaveLength(0);
  });

  it('상태 변경 안내가 남은 채로 방송 ID가 바뀌면 새 방송 화면에는 안내가 없다', async () => {
    onDetail((n, id) =>
      id === '2' ? HttpResponse.json(body(2, live)) : HttpResponse.json(body(1, n === 1 ? interrupted('10:08:00') : live)),
    );
    const { router } = renderApp('/broadcasts/1');
    await screen.findByText(T.status.INTERRUPTED);
    await advance(5_000);
    await untilIdle();
    expect(statusNotices()).toHaveLength(1);
    await act(() => router.navigate('/broadcasts/2'));
    await screen.findByRole('heading', { name: '방송 2' });
    expect(statusNotices()).toHaveLength(0);
  });

  it('설명이 null이면 설명을 보이지 않는다', async () => {
    onDetail(() => HttpResponse.json(body(3, { description: null })));
    renderApp('/broadcasts/3');
    expect(await screen.findByRole('heading', { name: '방송 3' })).toBeInTheDocument();
    expect(screen.queryByText('설명 3')).toBeNull();
  });

  it('알 수 없는 status는 응답 형식 오류로 첫 조회 실패 안내를 보인다', async () => {
    onDetail(() => HttpResponse.json(body(3, { status: 'PAUSED' })));
    renderApp('/broadcasts/3');
    expect(await screen.findByText(T.loadError)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '방송 3' })).toBeNull();
  });
});

describe('polling (FE-T089)', () => {
  it('응답이 끝난 5초 뒤에 다음 조회를 하고, 응답이 늦어도 요청을 겹치지 않는다', async () => {
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1))));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(4_700);
    expect(calls).toHaveLength(1);
    await advance(600);
    expect(calls).toHaveLength(2);
    await advance(8_000); // 두 번째 응답이 오지 않는 동안 새 요청 없음(공통 Client 기본 timeout 10초 안)
    expect(calls).toHaveLength(2);
    slow.resolve(HttpResponse.json(body(1)));
    await untilIdle();
    await advance(4_700);
    expect(calls).toHaveLength(2);
    await advance(600);
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it('polling 응답으로 INTERRUPTED→LIVE→ENDED 전이를 보이고, ENDED 뒤에는 조회하지 않는다', async () => {
    const sequence = [interrupted('10:08:00'), live, ended];
    onDetail((n) => HttpResponse.json(body(1, sequence[Math.min(n, 3) - 1])));
    renderApp('/broadcasts/1');
    expect(await screen.findByText(T.status.INTERRUPTED)).toBeInTheDocument();
    await advance(5_000);
    expect(await screen.findByText(T.status.LIVE)).toBeInTheDocument();
    await advance(5_000);
    expect(await screen.findByText(T.status.ENDED)).toBeInTheDocument();
    await advance(30_000);
    expect(calls).toHaveLength(3);
  });

  it('탭이 숨으면 멈추고, 다시 보이면 즉시 조회한 뒤 5초 간격으로 재개한다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    setVisibility('hidden');
    await advance(30_000);
    expect(calls).toHaveLength(1);
    setVisibility('visible');
    await settle();
    expect(calls).toHaveLength(2);
    await advance(5_000);
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it('수동 새로고침하면 다음 조회는 그 응답이 끝난 5초 뒤다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    const { user } = renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(3_000);
    await user.click(screen.getByRole('button', { name: T.refresh }));
    await untilIdle();
    expect(calls).toHaveLength(2);
    await advance(4_700); // 처음 예약(5초 지점)은 지워져 요청 없음
    expect(calls).toHaveLength(2);
    await advance(600);
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it('조회 중에 탭을 숨겼다 다시 보이면 겹치지 않고 기다렸다가, 그 응답 뒤 즉시 1회 조회하고 5초 간격으로 이어간다', async () => {
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1, live))));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(5_000);
    expect(calls).toHaveLength(2);
    setVisibility('hidden');
    setVisibility('visible');
    await advance(1_000);
    expect(calls).toHaveLength(2);
    slow.resolve(HttpResponse.json(body(1, live)));
    await untilIdle();
    expect(calls).toHaveLength(3); // 탭이 다시 보이기 전에 시작한 응답으로 복귀 조회를 대신하지 않는다
    await advance(4_700);
    expect(calls).toHaveLength(3);
    await advance(600);
    expect(calls).toHaveLength(4);
    expect(maxActive).toBe(1);
  });

  it('첫 조회 중에 탭을 숨겼다 다시 보여도 그 응답으로 대신하지 않고, 응답 뒤 즉시 1회 조회한다', async () => {
    const first = deferred();
    onDetail((n) => (n === 1 ? first.promise : HttpResponse.json(body(1, live))));
    renderApp('/broadcasts/1');
    await waitFor(() => expect(calls).toHaveLength(1));
    setVisibility('hidden');
    setVisibility('visible');
    first.resolve(HttpResponse.json(body(1, live)));
    await screen.findByRole('heading', { name: '방송 1' });
    await untilIdle();
    expect(calls).toHaveLength(2);
    await advance(4_700);
    expect(calls).toHaveLength(2);
    expect(maxActive).toBe(1);
  });

  it.each([
    ['ENDED', () => HttpResponse.json(body(1, ended))],
    ['실패', serverError],
    ['404', notFound],
  ])('조회 중 탭 복귀 뒤 그 응답이 %s이면 보류한 조회를 하지 않는다', async (_, response) => {
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1, live))));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(5_000);
    setVisibility('hidden');
    setVisibility('visible');
    slow.resolve(response());
    await untilIdle();
    await advance(10_000);
    expect(calls).toHaveLength(2);
  });

  it('조회 중 탭 복귀 뒤 응답 전에 다시 숨으면 보류한 조회를 하지 않고, 다시 보일 때 1건만 조회한다', async () => {
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1, live))));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(5_000);
    setVisibility('hidden');
    setVisibility('visible');
    setVisibility('hidden');
    slow.resolve(HttpResponse.json(body(1, live)));
    await untilIdle();
    await advance(30_000);
    expect(calls).toHaveLength(2);
    setVisibility('visible');
    await untilIdle();
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it('조회 중에 누른 새로고침은 요청을 늘리지 않고, 요청이 없을 때 누르면 바로 1건 조회한다', async () => {
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1))));
    const { user } = renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    const refresh = screen.getByRole('button', { name: T.refresh });
    await user.click(refresh);
    expect(calls).toHaveLength(2);
    expect(refresh).toHaveAttribute('aria-disabled', 'true');
    await user.click(refresh);
    expect(calls).toHaveLength(2);
    slow.resolve(HttpResponse.json(body(1)));
    await untilIdle();
    expect(refresh).not.toHaveAttribute('aria-disabled', 'true');
    expect(maxActive).toBe(1);
  });
});

describe('재연결 남은 시간·0초 이후 (FE-T090)', () => {
  it('마감 절대 시각과 1초마다 줄어드는 남은 시간을 보이고, 남은 시간은 live region 밖에 있다', async () => {
    onDetail(() => HttpResponse.json(body(1, interrupted('10:08:00'))));
    renderApp('/broadcasts/1');
    const remaining = await screen.findByText(T.remaining(120));
    await advance(1_000);
    expect(remaining).toHaveTextContent(T.remaining(119));
    expect(remaining.closest('[role="status"], [role="alert"], [aria-live]')).toBeNull();
    expect(document.querySelector(`time[dateTime="${at('10:08:00')}"]`)).not.toBeNull();
  });

  it('0초가 지나도 재연결 대기를 유지하고 확인 중 안내와 함께 1회만 조회한다', async () => {
    vi.setSystemTime(new Date(at('10:07:58')));
    onDetail(() => HttpResponse.json(body(1, interrupted('10:08:00'))));
    renderApp('/broadcasts/1');
    await screen.findByText(T.remaining(2));
    await advance(2_000);
    expect(calls).toHaveLength(2);
    expect(screen.getByText(T.status.INTERRUPTED)).toBeInTheDocument();
    expect(screen.getAllByRole('status').some((el) => el.textContent === T.expired)).toBe(true);
    await advance(4_700); // 같은 마감으로 다시 받아도 추가 즉시 조회 없음
    expect(calls).toHaveLength(2);
    await advance(600);
    expect(calls).toHaveLength(3);
  });

  it('0초에 요청이 진행 중이면 그 응답으로 대신하지 않고, 같은 마감이면 완료 뒤 1회 조회한다', async () => {
    vi.setSystemTime(new Date(at('10:07:54')));
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1, interrupted('10:08:00')))));
    renderApp('/broadcasts/1');
    await screen.findByText(T.status.INTERRUPTED);
    await advance(5_000); // 10:07:59 두 번째 요청 시작
    await advance(2_000); // 10:08:01 마감 경과, 요청 진행 중
    expect(calls).toHaveLength(2);
    slow.resolve(HttpResponse.json(body(1, interrupted('10:08:00'))));
    await untilIdle();
    expect(calls).toHaveLength(3);
    await advance(4_700);
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it.each([
    ['LIVE', () => HttpResponse.json(body(1, live))],
    ['ENDED', () => HttpResponse.json(body(1, ended))],
    ['404', notFound],
    ['새 마감', () => HttpResponse.json(body(1, interrupted('10:12:00')))],
    ['실패', serverError],
  ])('0초에 진행 중이던 요청의 응답이 %s이면 마감 확인 조회를 하지 않는다', async (_, response) => {
    vi.setSystemTime(new Date(at('10:07:54')));
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1, interrupted('10:08:00')))));
    renderApp('/broadcasts/1');
    await screen.findByText(T.status.INTERRUPTED);
    await advance(7_000);
    slow.resolve(response());
    await untilIdle();
    await advance(4_700);
    expect(calls).toHaveLength(2);
  });

  it('탭이 숨은 동안 0초가 지나면 조회하지 않고, 다시 보이면 1건만 조회한다', async () => {
    vi.setSystemTime(new Date(at('10:07:58')));
    onDetail(() => HttpResponse.json(body(1, interrupted('10:08:00'))));
    renderApp('/broadcasts/1');
    await screen.findByText(T.remaining(2));
    setVisibility('hidden');
    await advance(10_000);
    expect(calls).toHaveLength(1);
    setVisibility('visible');
    await settle();
    await advance(4_700);
    expect(calls).toHaveLength(2);
    expect(maxActive).toBe(1);
  });

  it('갱신이 실패해 자동 조회가 멈춘 뒤 0초가 지나면 확인 중이 아니라 새로고침을 안내한다', async () => {
    vi.setSystemTime(new Date(at('10:07:50')));
    onDetail((n) => (n === 1 ? HttpResponse.json(body(1, interrupted('10:08:00'))) : serverError()));
    renderApp('/broadcasts/1');
    await screen.findByText(T.status.INTERRUPTED);
    await advance(5_000);
    expect(await screen.findByText(T.staleWarning)).toBeInTheDocument();
    await advance(6_000);
    const texts = screen.getAllByRole('status').map((el) => el.textContent);
    expect(texts).toContain(T.expiredStale);
    expect(texts).not.toContain(T.expired);
    expect(calls).toHaveLength(2);
  });

  it('0초를 넘긴 진행 중 요청 동안 탭이 복귀해도, 응답 뒤 마감 확인과 복귀 조회를 합쳐 1건만 조회한다', async () => {
    vi.setSystemTime(new Date(at('10:07:54')));
    const slow = deferred();
    onDetail((n) => (n === 2 ? slow.promise : HttpResponse.json(body(1, interrupted('10:08:00')))));
    renderApp('/broadcasts/1');
    await screen.findByText(T.status.INTERRUPTED);
    await advance(5_000); // 10:07:59 두 번째 요청 시작
    setVisibility('hidden');
    setVisibility('visible');
    await advance(2_000); // 10:08:01 마감 경과
    slow.resolve(HttpResponse.json(body(1, interrupted('10:08:00'))));
    await untilIdle();
    expect(calls).toHaveLength(3);
    await advance(4_700);
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it('응답의 새 마감이 이미 지났으면 즉시 1회 확인하고, 같은 마감으로는 다시 즉시 조회하지 않는다', async () => {
    onDetail((n) => HttpResponse.json(body(1, interrupted(n === 1 ? '10:08:00' : '10:06:03'))));
    renderApp('/broadcasts/1');
    await screen.findByText(T.remaining(120));
    await advance(5_000); // 10:06:05 두 번째 응답의 마감 10:06:03은 이미 지남
    await untilIdle();
    expect(calls).toHaveLength(3);
    expect(screen.getAllByRole('status').some((el) => el.textContent === T.expired)).toBe(true);
    await advance(4_700);
    expect(calls).toHaveLength(3);
    await advance(600);
    expect(calls).toHaveLength(4);
    expect(maxActive).toBe(1);
  });

  it('마감 직전에 그렸어도 effect 시점에 이미 지났으면 0초 안내로 바뀐다', async () => {
    const deadline = at('10:06:00');
    vi.setSystemTime(new Date(Date.parse(deadline) + 500));
    vi.spyOn(Date, 'now').mockReturnValueOnce(Date.parse(deadline) - 1); // 렌더링 때 계산한 첫 남은 시간만 마감 전
    render(<ReconnectCountdown deadline={deadline} autoRefresh />);
    expect(screen.getByText(T.remaining(1))).toBeInTheDocument();
    await advance(0);
    expect(screen.getByRole('status')).toHaveTextContent(T.expired);
    expect(screen.queryByText(T.remaining(1))).toBeNull();
  });

  it('응답의 마감이 바뀌면 남은 시간을 다시 계산한다', async () => {
    onDetail((n) => HttpResponse.json(body(1, interrupted(n === 1 ? '10:08:00' : '10:10:00'))));
    renderApp('/broadcasts/1');
    await screen.findByText(T.remaining(120));
    await advance(5_000);
    expect(await screen.findByText(T.remaining(235))).toBeInTheDocument();
  });
});

describe('오류 (FE-T091)', () => {
  it('첫 조회 404는 찾을 수 없음과 목록 링크를 보이고 조회를 멈춘다', async () => {
    onDetail(notFound);
    renderApp('/broadcasts/1');
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: T.backToList })).toBeInTheDocument();
    await advance(20_000);
    expect(calls).toHaveLength(1);
  });

  it('갱신 중 404는 기존 상세를 지우고 찾을 수 없음을 보인다', async () => {
    onDetail((n) => (n === 1 ? HttpResponse.json(body(1, live)) : notFound()));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(5_000);
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '방송 1' })).toBeNull();
  });

  it('첫 조회 실패는 다시 시도로 1건 조회하고, 그 요청 중에는 다시 시도를 aria-disabled로 막는다', async () => {
    const slow = deferred();
    onDetail((n) => (n === 1 ? serverError() : slow.promise));
    const { user } = renderApp('/broadcasts/1');
    const retry = await screen.findByRole('button', { name: T.retry });
    await user.click(retry);
    expect(retry).toHaveAttribute('aria-disabled', 'true');
    await user.click(retry);
    expect(calls).toHaveLength(2);
    slow.resolve(HttpResponse.json(body(1)));
    expect(await screen.findByRole('heading', { name: '방송 1' })).toBeInTheDocument();
    expect(maxActive).toBe(1);
  });

  it('갱신 실패는 마지막 정보와 경고를 보이고 자동 조회를 멈추며, 다시 시도가 성공하면 재개한다', async () => {
    onDetail((n) => (n === 2 ? serverError() : HttpResponse.json(body(1, live))));
    const { user } = renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(5_000);
    expect(await screen.findByText(T.staleWarning)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: '방송 1' })).toBeInTheDocument();
    await advance(30_000);
    setVisibility('hidden');
    setVisibility('visible');
    await settle();
    expect(calls).toHaveLength(2); // 시간 경과·탭 복귀로 자동 재요청 없음

    await user.click(screen.getByRole('button', { name: T.retry }));
    await settle();
    expect(calls).toHaveLength(3);
    expect(screen.queryByText(T.staleWarning)).toBeNull();
    await advance(5_000);
    expect(calls).toHaveLength(4);
  });

  it('인증 초기화가 끝난 로그인 상태에서 상세 401을 받아도 Refresh·/me 요청 없이 인증 상태가 그대로다(none 범위)', async () => {
    let meCalls = 0;
    let refreshCalls = 0;
    server.use(
      http.get(ME, () => {
        meCalls += 1;
        return HttpResponse.json({ memberId: 7, accountType: 'LOCAL', username: 'u', email: 'u@example.com', emailVerified: true, nickname: '닉', role: 'USER', accountStatus: 'ACTIVE' });
      }),
      http.post(REFRESH, () => {
        refreshCalls += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    onDetail(() => HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: PROBLEM }));
    const fake = createFakeBroadcastChannelClass();
    const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
    const { router } = renderApp('/app', adapter);
    // 인증 초기화가 끝나 로그인 상태가 된 뒤에 상세로 간다(초기화와 상세 조회가 겹치지 않게).
    // /me는 인증 확인(initialization)과 /app 레이아웃 프로필 조회(session)가 같은 경로를 부르므로, 상세로 가기 전 값과 비교한다
    expect(await screen.findByRole('button', { name: '로그아웃' })).toBeInTheDocument();
    expect(await screen.findByText('닉')).toBeInTheDocument(); // 레이아웃 프로필 조회까지 끝남
    await settle();
    const meBefore = meCalls;
    expect(meBefore).toBeGreaterThanOrEqual(1);
    expect(refreshCalls).toBe(0);
    await act(() => router.navigate('/broadcasts/1'));
    expect(await screen.findByText(T.loadError)).toBeInTheDocument();
    expect(calls).toEqual(['1']);
    await settle();
    expect(meCalls).toBe(meBefore); // 상세 401은 /me·Refresh를 부르지 않는다
    expect(refreshCalls).toBe(0);
    await act(() => router.navigate('/app'));
    // 로그인 상태 그대로(풀렸다면 보호 경로가 다른 곳으로 보낸다). 돌아오면 레이아웃이 다시 마운트돼 프로필 /me를 다시 부를 수 있어 /me 수는 보지 않는다
    expect(await screen.findByRole('button', { name: '로그아웃' })).toBeInTheDocument();
    await settle();
    expect(refreshCalls).toBe(0);
  });
});

describe('정리·늦은 응답 (FE-T092)', () => {
  it('방송 ID가 바뀌면 이전 방송의 요청을 취소하고, 늦은 응답은 화면을 바꾸지 않는다', async () => {
    const first = deferred();
    onDetail((_, id) => (id === '1' ? first.promise : HttpResponse.json(body(2, live))));
    const { router } = renderApp('/broadcasts/1');
    await waitFor(() => expect(calls).toEqual(['1']));
    expect(signals[0]!.aborted).toBe(false);
    await act(() => router.navigate('/broadcasts/2'));
    expect(signals[0]!.aborted).toBe(true); // 늦은 응답을 돌려주기 전에 이미 취소됐다
    expect(await screen.findByRole('heading', { name: '방송 2' })).toBeInTheDocument();
    expect(signals[1]!.aborted).toBe(false);
    first.resolve(HttpResponse.json(body(1, live)));
    await settle();
    expect(screen.queryByRole('heading', { name: '방송 1' })).toBeNull();
    expect(screen.getByRole('heading', { name: '방송 2' })).toBeInTheDocument();
    await advance(5_000);
    expect(calls).toEqual(['1', '2', '2']);
  });

  it('요청이 진행 중일 때 화면을 떠나면 그 요청을 취소하고, 늦은 응답이 와도 더 조회하지 않는다', async () => {
    server.use(http.get(LIST, () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })));
    const slow = deferred();
    onDetail(() => slow.promise);
    const { router } = renderApp('/broadcasts/1');
    await waitFor(() => expect(calls).toHaveLength(1));
    expect(signals[0]!.aborted).toBe(false);
    await act(() => router.navigate('/broadcasts'));
    expect(signals[0]!.aborted).toBe(true); // 늦은 응답을 돌려주기 전에 이미 취소됐다
    slow.resolve(HttpResponse.json(body(1, live)));
    await advance(30_000);
    expect(calls).toHaveLength(1);
    expect(screen.queryByRole('heading', { name: '방송 1' })).toBeNull();
  });

  it('화면을 떠나면 polling 타이머와 마감 타이머를 각각 해제하고 더 조회하지 않는다', async () => {
    server.use(http.get(LIST, () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })));
    onDetail(() => HttpResponse.json(body(1, interrupted('10:16:00'))));
    // 가짜 타이머 위에서 예약·해제를 기록한다. 늦게 실행된 타이머는 disposed 가드가 막으므로 요청 수만으로는 해제를 증명하지 못한다
    const scheduled: { id: unknown; delay: number }[] = [];
    const realSet = globalThis.setTimeout;
    const setSpy = vi.spyOn(globalThis, 'setTimeout').mockImplementation(((handler: TimerHandler, delay?: number, ...args: unknown[]) => {
      const id = realSet(handler, delay, ...args);
      scheduled.push({ id, delay: delay ?? 0 });
      return id;
    }) as typeof setTimeout);
    const clearSpy = vi.spyOn(globalThis, 'clearTimeout');
    try {
      const { router } = renderApp('/broadcasts/1');
      await screen.findByRole('heading', { name: '방송 1' });
      await untilIdle();
      // polling은 응답 완료 DETAIL_POLL_MS 뒤, 마감 대기는 마감 10:16:00까지(약 10분). 카운트다운(1초 이하)·공통 Client timeout(10초)과 겹치지 않는다
      const poll = scheduled.filter((t) => t.delay === DETAIL_POLL_MS).at(-1);
      const deadline = scheduled.filter((t) => t.delay > 60_000).at(-1);
      expect(poll).toBeDefined();
      expect(deadline).toBeDefined();
      const cleared = () => clearSpy.mock.calls.map(([id]) => id);
      expect(cleared()).not.toContain(poll!.id);
      expect(cleared()).not.toContain(deadline!.id);
      await act(() => router.navigate('/broadcasts'));
      expect(cleared()).toContain(poll!.id);
      expect(cleared()).toContain(deadline!.id);
      await advance(30_000); // polling·0초 조회 모두 없음
      expect(calls).toHaveLength(1);
    } finally {
      setSpy.mockRestore();
      clearSpy.mockRestore();
    }
  });
});

describe('시청 영역 (FE-T097)', () => {
  const denied = () => Promise.reject(new DOMException('거부', 'NotAllowedError'));
  const video = () => document.querySelector('video');
  const button = (name: string) => screen.queryByRole('button', { name });
  /** index번째(기본 마지막) 시청 연결의 상태 알림을 흉내 낸다. */
  const emit = async (state: MediaConnectionState, index = -1) => {
    act(() => (start.mock.calls.at(index)?.[0] as PlaybackOptions).onStateChange(state));
    await settle();
  };
  const lost = () => emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
  const started = (times: number) => waitFor(() => expect(start).toHaveBeenCalledTimes(times));

  /** LIVE 방송에 들어와 재생까지 한다. */
  async function watch() {
    const app = renderApp('/broadcasts/1');
    await started(1);
    await emit({ kind: 'connected' });
    return app;
  }

  it('LIVE면 자동으로 한 번 연결해 소리와 함께 재생하고, 반복 조회에도 연결을 늘리지 않는다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    renderApp('/broadcasts/1');
    expect(await screen.findByText(W.connecting)).toBeInTheDocument();
    await started(1);
    await emit({ kind: 'connected' });
    const shown = video()!;
    expect(shown).toHaveAttribute('playsinline');
    expect(shown).toHaveAttribute('controls');
    expect(shown.srcObject).toBe((start.mock.results[0]?.value as { stream: MediaStream }).stream);
    expect(shown.muted).toBe(false);
    expect(play).toHaveBeenCalledTimes(1);
    await advance(5_000);
    await advance(5_000);
    await untilIdle();
    expect(calls.length).toBeGreaterThan(2);
    expect(playbackCalls).toEqual(['1']);
    expect(start).toHaveBeenCalledTimes(1);
    expect(play).toHaveBeenCalledTimes(1);
    expect(video()).toBe(shown);
  });

  it('StrictMode의 이중 실행에도 열린 연결은 하나다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    const router = createMemoryRouter(appRoutes, { initialEntries: ['/broadcasts/1'] });
    render(
      <StrictMode>
        <AppProviders router={router} adapter={unavailableAuthAdapter} client={apiClient} />
      </StrictMode>,
    );
    await waitFor(() => expect(start).toHaveBeenCalled());
    await settle();
    expect(closes.filter((close) => close.mock.calls.length === 0)).toHaveLength(1);
    await emit({ kind: 'connected' });
    expect(video()).not.toBeNull();
  });

  it('READY면 연결하지 않고, LIVE가 되면 자동으로 연결한다', async () => {
    onDetail((n) => HttpResponse.json(body(1, n === 1 ? {} : live)));
    renderApp('/broadcasts/1');
    expect(await screen.findByText(W.ready)).toBeInTheDocument();
    expect(playbackCalls).toEqual([]);
    await advance(5_000);
    await started(1);
  });

  it('소리가 막히면 음소거로 재생하며 연결 실패와 다르게 안내하고, 소리 켜기로 소리를 낸다', async () => {
    play.mockImplementationOnce(denied);
    onDetail(() => HttpResponse.json(body(1, live)));
    const { user } = await watch();
    expect(await screen.findByText(W.muted)).toBeInTheDocument();
    expect(video()!.muted).toBe(true);
    expect(screen.queryByText(W.failed)).toBeNull();
    expect(button(W.reconnect)).toBeNull();
    await user.click(button(W.unmute)!);
    await settle();
    expect(video()!.muted).toBe(false);
    expect(screen.queryByText(W.muted)).toBeNull();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('플레이어의 기본 컨트롤로 소리를 켜도 음소거 안내를 지운다', async () => {
    play.mockImplementationOnce(denied);
    onDetail(() => HttpResponse.json(body(1, live)));
    await watch();
    await screen.findByText(W.muted);
    act(() => {
      video()!.muted = false;
      video()!.dispatchEvent(new Event('volumechange'));
    });
    expect(screen.queryByText(W.muted)).toBeNull();
  });

  it('음소거 재생도 막히면 직접 재생하게 한다', async () => {
    play.mockImplementationOnce(denied).mockImplementationOnce(denied);
    onDetail(() => HttpResponse.json(body(1, live)));
    const { user } = await watch();
    expect(await screen.findByText(W.blocked)).toBeInTheDocument();
    expect(screen.queryByText(W.failed)).toBeNull();
    await user.click(button(W.play)!);
    await settle();
    expect(video()!.muted).toBe(false);
    expect(screen.queryByText(W.blocked)).toBeNull();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('플레이어의 기본 컨트롤로 재생해도 직접 재생 안내를 지운다', async () => {
    play.mockImplementationOnce(denied).mockImplementationOnce(denied);
    onDetail(() => HttpResponse.json(body(1, live)));
    await watch();
    await screen.findByText(W.blocked);
    act(() => void video()!.dispatchEvent(new Event('playing')));
    expect(screen.queryByText(W.blocked)).toBeNull();
    expect(screen.getByText(W.muted)).toBeInTheDocument(); // 막힌 뒤라 음소거 상태다
  });

  it('일시적 끊김은 영상을 유지하고 안내만 한다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    await watch();
    await emit({ kind: 'disconnected' });
    expect(screen.getByText(W.unstable)).toBeInTheDocument();
    expect(video()).not.toBeNull();
    expect(calls).toHaveLength(1);
    await emit({ kind: 'connected' });
    expect(screen.queryByText(W.unstable)).toBeNull();
    expect(play).toHaveBeenCalledTimes(1);
  });

  it('연결이 실패하면 방송 상태를 1회 조회하고, 여전히 LIVE면 오류와 다시 연결을 보인다', async () => {
    const check = deferred();
    onDetail((n) => (n === 2 ? check.promise : HttpResponse.json(body(1, live))));
    const { user } = await watch();
    await lost();
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(screen.getByText(W.checking)).toBeInTheDocument();
    expect(button(W.reconnect)).toBeNull();
    expect(video()).toBeNull();
    check.resolve(HttpResponse.json(body(1, live)));
    expect(await screen.findByText(W.failed)).toBeInTheDocument();
    await advance(1_000);
    expect(calls).toHaveLength(2);
    expect(start).toHaveBeenCalledTimes(1); // 자동으로 다시 연결하지 않는다
    await user.dblClick(button(W.reconnect)!);
    await started(2);
    await settle();
    expect(playbackCalls).toEqual(['1', '1']);
    await emit({ kind: 'connected' });
    expect(video()).not.toBeNull();
    expect(screen.queryByText(W.failed)).toBeNull();
  });

  it('상태 확인 결과가 INTERRUPTED면 연결 오류 대신 방송자를 기다린다고 안내한다', async () => {
    onDetail((n) => HttpResponse.json(body(1, n === 1 ? live : interrupted('10:08:00'))));
    await watch();
    await lost();
    expect(await screen.findByText(W.interrupted)).toBeInTheDocument();
    expect(screen.queryByText(W.failed)).toBeNull();
    expect(button(W.reconnect)).toBeNull();
  });

  it('상태 확인이 실패하면 방송 상태를 바꾸지 않고 다시 보내지 않는다', async () => {
    onDetail((n) => (n === 1 ? HttpResponse.json(body(1, live)) : serverError()));
    await watch();
    await lost();
    expect(await screen.findByText(T.staleWarning)).toBeInTheDocument();
    expect(screen.getByText(T.status.LIVE)).toBeInTheDocument();
    expect(screen.getByText(W.failed)).toBeInTheDocument();
    await advance(20_000);
    expect(calls).toHaveLength(2);
  });

  it('조회 중에 연결이 실패하면 그 응답 뒤에 1회 확인하고 요청을 겹치지 않는다', async () => {
    const poll = deferred();
    onDetail((n) => (n === 2 ? poll.promise : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(2));
    await lost();
    expect(calls).toHaveLength(2);
    expect(screen.getByText(W.checking)).toBeInTheDocument();
    poll.resolve(HttpResponse.json(body(1, live)));
    await waitFor(() => expect(calls).toHaveLength(3));
    await untilIdle();
    await advance(1_000);
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
    expect(screen.getByText(W.failed)).toBeInTheDocument();
  });

  it('조회 중에 연결이 실패했는데 그 응답이 ENDED면 더 확인하지 않고, 탭에 돌아와도 조회하지 않는다', async () => {
    const poll = deferred();
    onDetail((n) => (n === 2 ? poll.promise : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(2));
    await lost();
    poll.resolve(HttpResponse.json(body(1, ended)));
    expect(await screen.findByText(W.ended)).toBeInTheDocument();
    setVisibility('hidden');
    setVisibility('visible');
    await advance(20_000);
    expect(calls).toHaveLength(2);
  });

  it('조회 중에 연결이 실패했는데 그 조회도 실패하면 더 조회하지 않는다', async () => {
    const poll = deferred();
    onDetail((n) => (n === 2 ? poll.promise : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(2));
    await lost();
    poll.resolve(serverError());
    expect(await screen.findByText(T.staleWarning)).toBeInTheDocument();
    await advance(20_000);
    expect(calls).toHaveLength(2);
    expect(screen.getByText(W.failed)).toBeInTheDocument();
  });

  it('숨은 탭에서 접수한 확인은 탭이 보인 뒤 진행 중이던 조회가 실패해도 1회 한다', async () => {
    const poll = deferred();
    onDetail((n) => (n === 2 ? poll.promise : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(2));
    setVisibility('hidden');
    await lost();
    setVisibility('visible');
    expect(calls).toHaveLength(2); // 진행 중인 조회가 끝나기를 기다린다
    poll.resolve(serverError());
    await waitFor(() => expect(calls).toHaveLength(3));
    expect(await screen.findByText(W.failed)).toBeInTheDocument();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(4)); // 확인이 성공해 멈췄던 자동 조회를 재개한다
  });

  it('보이는 탭에서 접수한 확인은 탭이 숨은 동안 진행 중이던 조회가 실패하면 끝내고, 돌아와도 조회하지 않는다', async () => {
    const poll = deferred();
    onDetail((n) => (n === 2 ? poll.promise : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(2));
    await lost();
    setVisibility('hidden');
    poll.resolve(serverError());
    await screen.findByText(T.staleWarning);
    setVisibility('visible');
    await advance(20_000);
    expect(calls).toHaveLength(2);
    expect(screen.getByText(W.failed)).toBeInTheDocument();
  });

  it('앞선 조회가 실패해 멈춘 상태에서 연결이 실패해도 1회 확인하고, 성공하면 조회를 재개한다', async () => {
    onDetail((n) => (n === 2 ? serverError() : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await screen.findByText(T.staleWarning);
    expect(video()).not.toBeNull(); // 조회 실패로는 재생을 끊지 않는다
    await lost();
    await waitFor(() => expect(calls).toHaveLength(3));
    await untilIdle();
    expect(screen.queryByText(T.staleWarning)).toBeNull();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(4));
  });

  it('숨은 탭에서 연결이 실패하면 탭이 보일 때 1회 확인한다', async () => {
    onDetail((n) => (n === 2 ? serverError() : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await screen.findByText(T.staleWarning); // 탭 복귀만으로는 조회하지 않는 상태(FE-D102 (4))
    setVisibility('hidden');
    await lost();
    await advance(20_000);
    expect(calls).toHaveLength(2);
    expect(start).toHaveBeenCalledTimes(1);
    setVisibility('visible');
    await waitFor(() => expect(calls).toHaveLength(3));
    await untilIdle();
    await advance(1_000);
    expect(calls).toHaveLength(3);
    expect(screen.getByText(W.failed)).toBeInTheDocument();
  });

  it('조회 중에 탭이 숨고 연결이 실패했으면, 그 조회가 실패해도 탭이 보일 때 1회 확인한다', async () => {
    const poll = deferred();
    onDetail((n) => (n === 2 ? poll.promise : HttpResponse.json(body(1, live))));
    await watch();
    await advance(5_000);
    await waitFor(() => expect(calls).toHaveLength(2));
    setVisibility('hidden');
    await lost();
    poll.resolve(serverError());
    await screen.findByText(T.staleWarning);
    await advance(20_000);
    expect(calls).toHaveLength(2);
    setVisibility('visible');
    await waitFor(() => expect(calls).toHaveLength(3));
    expect(await screen.findByText(W.failed)).toBeInTheDocument();
    expect(calls).toHaveLength(3);
  });

  it('음소거 재생 중 연결이 불안정하면 불안정 안내와 소리 켜기를 함께 보이고, 복구되면 불안정 안내만 지운다', async () => {
    play.mockImplementationOnce(denied);
    onDetail(() => HttpResponse.json(body(1, live)));
    await watch();
    await screen.findByText(W.muted);
    await emit({ kind: 'disconnected' });
    expect(screen.getByText(W.unstable)).toBeInTheDocument();
    expect(button(W.unmute)).not.toBeNull();
    await emit({ kind: 'connected' });
    expect(screen.queryByText(W.unstable)).toBeNull();
    expect(screen.getByText(W.muted)).toBeInTheDocument();
    expect(button(W.unmute)).not.toBeNull();
  });

  it('재생이 막힌 동안에는 연결이 불안정해도 직접 재생 안내를 유지한다', async () => {
    play.mockImplementationOnce(denied).mockImplementationOnce(denied);
    onDetail(() => HttpResponse.json(body(1, live)));
    await watch();
    await screen.findByText(W.blocked);
    await emit({ kind: 'disconnected' });
    expect(screen.getByText(W.blocked)).toBeInTheDocument();
    expect(screen.queryByText(W.unstable)).toBeNull();
    expect(button(W.play)).not.toBeNull();
  });

  it('안내 영역은 연결·재생·실패 동안 같은 요소다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    renderApp('/broadcasts/1');
    const region = await screen.findByText(W.connecting);
    expect(region).toHaveAttribute('role', 'status');
    await started(1);
    await emit({ kind: 'connected' });
    await emit({ kind: 'disconnected' });
    expect(screen.getByText(W.unstable)).toBe(region);
    await lost();
    expect(await screen.findByText(W.failed)).toBe(region);
  });

  it('누른 버튼이 사라져도 포커스를 시청 영역 안에 둔다', async () => {
    play.mockImplementationOnce(denied);
    onDetail(() => HttpResponse.json(body(1, live)));
    const { user } = await watch();
    await screen.findByText(W.muted);
    await user.click(button(W.unmute)!);
    await settle();
    expect(button(W.unmute)).toBeNull();
    expect(screen.getByRole('region', { name: W.label })).toHaveFocus();
    await lost();
    await screen.findByText(W.failed);
    await user.click(button(W.reconnect)!);
    expect(button(W.reconnect)).toBeNull();
    expect(screen.getByRole('region', { name: W.label })).toHaveFocus();
  });

  it('숨은 탭에서도 재생을 유지하고 조회하지 않는다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    await watch();
    setVisibility('hidden');
    await advance(20_000);
    expect(calls).toHaveLength(1);
    expect(closes[0]).not.toHaveBeenCalled();
    expect(video()).not.toBeNull();
  });

  it('INTERRUPTED면 연결을 닫고, LIVE로 돌아오면 누르지 않아도 한 번 다시 연결한다(FE-D131)', async () => {
    onDetail((n) => HttpResponse.json(body(1, n === 2 ? interrupted('10:08:00') : live)));
    await watch();
    await advance(5_000);
    expect(await screen.findByText(W.interrupted)).toBeInTheDocument();
    expect(closes[0]).toHaveBeenCalledTimes(1);
    expect(video()).toBeNull();
    expect(button(W.reconnect)).toBeNull();
    await advance(5_000);
    await started(2);
    await advance(5_000);
    expect(start).toHaveBeenCalledTimes(2);
  });

  it('INTERRUPTED로 들어왔어도 LIVE가 되면 한 번 자동으로 연결한다(FE-D131 (1))', async () => {
    onDetail((n) => HttpResponse.json(body(1, n === 1 ? interrupted('10:08:00') : live)));
    renderApp('/broadcasts/1');
    await screen.findByText(W.interrupted);
    expect(playbackCalls).toEqual([]);
    await advance(5_000);
    await started(1);
  });

  it('자동 복구가 실패하면 다시 시도하지 않고 다시 연결을 안내하며, 다음 LIVE 복귀에서 다시 한 번 연결한다', async () => {
    let current: Record<string, unknown> = live;
    onDetail(() => HttpResponse.json(body(1, current)));
    await watch();
    current = interrupted('10:08:00');
    await advance(5_000);
    await screen.findByText(W.interrupted);
    current = live;
    await advance(5_000);
    await started(2);
    await lost();
    await screen.findByText(W.failed);
    await advance(5_000);
    expect(start).toHaveBeenCalledTimes(2);
    current = interrupted('10:08:00');
    await advance(5_000);
    await screen.findByText(W.interrupted);
    current = live;
    await advance(5_000);
    await started(3);
  });

  it('ENDED면 연결을 닫고 다시 연결을 보이지 않는다', async () => {
    onDetail((n) => HttpResponse.json(body(1, n === 1 ? live : ended)));
    await watch();
    const shown = video()!;
    await advance(5_000);
    expect(await screen.findByText(W.ended)).toBeInTheDocument();
    expect(closes[0]).toHaveBeenCalledTimes(1);
    expect(video()).toBeNull();
    expect(shown.srcObject).toBeNull();
    expect(button(W.reconnect)).toBeNull();
  });

  it('갱신 중 404면 연결을 닫는다', async () => {
    onDetail((n) => (n === 1 ? HttpResponse.json(body(1, live)) : notFound()));
    await watch();
    await advance(5_000);
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(closes[0]).toHaveBeenCalledTimes(1);
    expect(video()).toBeNull();
  });

  it('다른 방송으로 바뀌면 이전 연결을 닫고, 이전 연결의 늦은 알림은 새 화면을 바꾸지 않는다', async () => {
    onDetail((_, id) => HttpResponse.json(body(Number(id), live)));
    const { router } = await watch();
    await act(() => router.navigate('/broadcasts/2'));
    await started(2);
    expect(closes[0]).toHaveBeenCalledTimes(1);
    expect(playbackCalls).toEqual(['1', '2']);
    const before = calls.length;
    await emit({ kind: 'failed', failure: { kind: 'timeout' } }, 0);
    expect(screen.getByText(W.connecting)).toBeInTheDocument();
    expect(calls).toHaveLength(before);
    expect(closes[1]).not.toHaveBeenCalled();
  });

  it('화면을 떠나면 연결을 닫는다', async () => {
    server.use(http.get(LIST, () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })));
    onDetail(() => HttpResponse.json(body(1, live)));
    const { router } = await watch();
    await act(() => router.navigate('/broadcasts'));
    expect(closes[0]).toHaveBeenCalledTimes(1);
  });
});

// FE-T102: 시청자 수 표시(FE-D133~FE-D136). 조회 시점·실패 세부는 useViewerCount.test.ts가 검증한다.
describe('시청자 수 (FE-T102)', () => {
  const V = VIEWER_TEXT;
  function onViewers(resolver: (n: number, id: string) => Response | Promise<Response>) {
    server.use(
      http.get('*/api/v1/broadcasts/:id/viewers', ({ params }) => {
        viewerCalls.push(String(params.id));
        return resolver(viewerCalls.length, String(params.id));
      }),
    );
  }
  const viewers = (id: string, viewerCount: number | null) => HttpResponse.json({ broadcastId: Number(id), viewerCount });

  it('비로그인 사용자도 시청 플레이어 근처에서 시청 연결 기준 시청자 수를 보고, 값은 live region 밖에 있다', async () => {
    onDetail(() => HttpResponse.json(body(1, live)));
    renderApp('/broadcasts/1');
    const shown = await screen.findByText(V.count(3));
    expect(screen.getByText(V.basis)).toBeInTheDocument();
    expect(shown.closest('[role="status"], [aria-live]')).toBeNull();
    expect(viewerCalls).toEqual(['1']);
  });

  it('정상 집계 0은 시청 0으로, null은 확인 불가로 보인다', async () => {
    onViewers((n, id) => viewers(id, n === 1 ? 0 : null));
    onDetail(() => HttpResponse.json(body(1, live)));
    renderApp('/broadcasts/1');
    expect(await screen.findByText(V.count(0))).toBeInTheDocument();
    await advance(5_000);
    expect(await screen.findByText(V.unknown)).toBeInTheDocument();
    expect(screen.queryByText(V.count(0))).toBeNull();
  });

  it('첫 응답 전에는 숫자를 보이지 않는다', async () => {
    onViewers(() => new Promise<Response>(() => undefined));
    onDetail(() => HttpResponse.json(body(1, live)));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await settle();
    expect(viewerCalls).toEqual(['1']);
    expect(screen.queryByText(/^시청 \d+$/)).toBeNull();
    expect(screen.queryByText(V.unknown)).toBeNull();
  });

  it('READY면 조회하지 않고 보이지 않는다', async () => {
    onDetail(() => HttpResponse.json(body(1)));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await advance(10_000);
    expect(viewerCalls).toEqual([]);
    expect(screen.queryByText(V.basis)).toBeNull();
  });

  it('상세 갱신이 실패해 멈춰도 마지막 상태가 LIVE면 시청자 수는 계속 조회한다', async () => {
    onDetail((n) => (n === 2 ? serverError() : HttpResponse.json(body(1, live))));
    renderApp('/broadcasts/1');
    await screen.findByText(V.count(3));
    await advance(5_000);
    expect(await screen.findByText(T.staleWarning)).toBeInTheDocument();
    await advance(10_000);
    await settle();
    expect(calls).toHaveLength(2);
    // 0·5·10·15초 조회. 겹치거나 앞당겨진 조회가 있으면 4건을 넘는다
    expect(viewerCalls.length).toBeGreaterThanOrEqual(3);
    expect(viewerCalls.length).toBeLessThanOrEqual(4);
    expect(screen.getByText(V.count(3))).toBeInTheDocument();
  });

  it('상세가 404면 시청자 수를 조회하지 않는다', async () => {
    onDetail(() => notFound());
    renderApp('/broadcasts/1');
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    await advance(10_000);
    expect(viewerCalls).toEqual([]);
  });

  it('ENDED가 되면 시청자 수를 숨기고 더 조회하지 않는다', async () => {
    onDetail((n) => HttpResponse.json(body(1, n === 1 ? live : ended)));
    renderApp('/broadcasts/1');
    await screen.findByText(V.count(3));
    await advance(5_000);
    await waitFor(() => expect(screen.queryByText(V.basis)).toBeNull());
    const before = viewerCalls.length;
    await advance(15_000);
    expect(viewerCalls).toHaveLength(before);
  });

  it('시청자 수 404면 영역을 숨기고, 방송 상태와 시청 연결은 그대로다', async () => {
    onViewers(() => notFound());
    onDetail(() => HttpResponse.json(body(1, live)));
    renderApp('/broadcasts/1');
    await screen.findByRole('heading', { name: '방송 1' });
    await settle();
    await advance(10_000);
    expect(viewerCalls).toEqual(['1']);
    expect(screen.queryByText(V.basis)).toBeNull();
    expect(screen.queryByText(V.unknown)).toBeNull();
    expect(screen.queryByText(T.notFound)).toBeNull();
    expect(start).toHaveBeenCalledTimes(1);
    expect(closes[0]).not.toHaveBeenCalled();
  });
});

describe('채팅 패널 (FE-T105, FE-T107)', () => {
  const C = CHAT_TEXT;
  const panel = () => screen.queryByRole('region', { name: C.title });
  async function connect(socket: FakeWebSocket) {
    await act(async () => {
      socket.open();
      socket.receive(stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' }));
      socket.confirmSubscription();
    });
    await settle();
  }
  const notify = (socket: FakeWebSocket, type: string, data: object) =>
    act(async () =>
      socket.receive(
        stompFrame(
          'MESSAGE',
          { subscription: socket.headersOf('SUBSCRIBE').id!, 'message-id': 'n', destination: '/topic/chat/5' },
          JSON.stringify({ type, data: { broadcastId: 5, occurredAt: at('10:06:01'), ...data } }),
        ),
      ),
    );

  it.each([
    ['READY', {}],
    ['LIVE', live],
    ['INTERRUPTED', interrupted('10:08:00')],
  ])('%s 방송은 비로그인으로 구독하고 기록을 조회한다', async (_status, over) => {
    onDetail(() => HttpResponse.json(body(5, over)));
    renderApp('/broadcasts/5');
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    await connect(FakeWebSocket.instances[0]!);
    expect(FakeWebSocket.instances[0]!.headersOf('SUBSCRIBE').destination).toBe('/topic/chat/5');
    await waitFor(() => expect(chatCalls).toEqual(['5']));
    expect(await screen.findByText(C.empty)).toBeInTheDocument();
  });

  it('ENDED 방송은 연결하지 않고 기록만 조회한다 (FE-D163)', async () => {
    onDetail(() => HttpResponse.json(body(5, ended)));
    renderApp('/broadcasts/5');
    expect(await screen.findByText(C.empty)).toBeInTheDocument();
    expect(chatCalls).toEqual(['5']);
    expect(FakeWebSocket.instances).toHaveLength(0);
  });

  it('상태 알림을 받으면 polling을 기다리지 않고 상태를 다시 조회하고, 연속 알림은 한 번으로 합친다 (FE-D162)', async () => {
    onDetail((n) => HttpResponse.json(body(5, n === 1 ? live : interrupted('10:08:00'))));
    renderApp('/broadcasts/5');
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    const socket = FakeWebSocket.instances[0]!;
    await connect(socket);
    const before = Date.now();
    await notify(socket, 'BROADCAST_STATUS_CHANGED', { status: 'ENDED' });
    await notify(socket, 'BROADCAST_STATUS_CHANGED', { status: 'INTERRUPTED' });
    // 알림의 값(ENDED)은 화면에 쓰지 않는다. 값을 썼다면 연결을 닫았다
    expect(socket.commands()).not.toContain('DISCONNECT');
    await advance(SPREAD_MS);
    await untilIdle();
    expect(calls).toHaveLength(2);
    expect(Date.now() - before).toBeLessThan(DETAIL_POLL_MS);
    expect(await screen.findByText(T.statusChanged(T.status.INTERRUPTED))).toBeInTheDocument();
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  /** 상세 조회가 진행 중일 때 상태 알림을 받아 후속 조회가 기다린다. */
  async function pendingStatusCheck(after: () => Response) {
    const slow = deferred();
    onDetail((n) => (n === 1 ? HttpResponse.json(body(5, live)) : n === 2 ? slow.promise : after()));
    const app = renderApp('/broadcasts/5');
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    const socket = FakeWebSocket.instances[0]!;
    await connect(socket);
    await app.user.click(screen.getByRole('button', { name: T.refresh }));
    await waitFor(() => expect(calls).toHaveLength(2));
    await notify(socket, 'BROADCAST_STATUS_CHANGED', { status: 'ENDED' });
    await notify(socket, 'BROADCAST_STATUS_CHANGED', { status: 'ENDED' });
    await advance(SPREAD_MS);
    expect(calls).toHaveLength(2);
    return { ...app, slow, socket };
  }

  it('조회 중에 상태 알림을 받았는데 그 조회가 실패해도 후속 조회를 한 번 해 ENDED를 알아낸다 (FE-D162)', async () => {
    const { slow, socket } = await pendingStatusCheck(() => HttpResponse.json(body(5, ended)));
    slow.resolve(serverError());
    await waitFor(() => expect(calls).toHaveLength(3));
    expect(await screen.findByText(T.statusChanged(T.status.ENDED))).toBeInTheDocument();
    await waitFor(() => expect(socket.commands()).toContain('DISCONNECT'));
    await advance(20_000);
    expect(calls).toHaveLength(3);
    expect(maxActive).toBe(1);
  });

  it('상태 알림의 후속 조회도 실패하면 기존대로 자동 조회를 멈춘다 (FE-D162, FE-D102)', async () => {
    const { slow } = await pendingStatusCheck(serverError);
    slow.resolve(serverError());
    await waitFor(() => expect(calls).toHaveLength(3));
    expect(await screen.findByText(T.staleWarning)).toBeInTheDocument();
    await advance(20_000);
    expect(calls).toHaveLength(3);
  });

  it('후속 조회를 기다리다 방송이 삭제되면 조회하지 않고, 늦은 실패도 반영하지 않는다 (FE-D163)', async () => {
    const { slow, socket } = await pendingStatusCheck(() => HttpResponse.json(body(5, live)));
    await notify(socket, 'BROADCAST_DELETED', {});
    slow.resolve(serverError());
    await settle();
    setVisibility('hidden');
    setVisibility('visible');
    await advance(20_000);
    expect(screen.getByText(T.notFound)).toBeInTheDocument();
    expect(calls).toHaveLength(2);
  });

  it('후속 조회를 기다리다 화면을 떠나면 늦은 실패가 와도 조회하지 않는다 (FE-D162)', async () => {
    server.use(http.get(LIST, () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })));
    const { slow, router } = await pendingStatusCheck(() => HttpResponse.json(body(5, live)));
    await act(() => router.navigate('/broadcasts'));
    slow.resolve(serverError());
    await advance(20_000);
    expect(calls).toHaveLength(2);
  });

  it('삭제 알림을 받으면 바로 찾을 수 없음을 보이고, 늦은 상세·채팅 응답이 화면을 되살리지 않는다 (FE-D163)', async () => {
    const slow = deferred();
    onDetail((n) => (n === 1 ? HttpResponse.json(body(5, live)) : slow.promise));
    const { user } = renderApp('/broadcasts/5');
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    const socket = FakeWebSocket.instances[0]!;
    await connect(socket);
    await user.click(screen.getByRole('button', { name: T.refresh }));
    await waitFor(() => expect(calls).toHaveLength(2));

    await notify(socket, 'BROADCAST_DELETED', {});
    expect(screen.getByText(T.notFound)).toBeInTheDocument();
    expect(panel()).toBeNull();
    expect(socket.commands()).toContain('DISCONNECT');

    slow.resolve(HttpResponse.json(body(5, live)));
    await settle();
    setVisibility('hidden');
    setVisibility('visible');
    await advance(60_000);
    expect(screen.getByText(T.notFound)).toBeInTheDocument();
    expect(calls).toHaveLength(2);
    expect(FakeWebSocket.instances).toHaveLength(1);
  });

  it('시청자 수 아래, 방송 정보 위에 있다', async () => {
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5');
    const viewers = await screen.findByText(VIEWER_TEXT.count(3));
    const info = screen.getByText('설명 5');
    expect(viewers.compareDocumentPosition(panel()!) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(panel()!.compareDocumentPosition(info) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('채팅 접속자 수는 채팅 패널 안에 시청자 수와 따로 보인다 (FE-T108)', async () => {
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5');
    const connections = await screen.findByText(CHAT_TEXT.connections(2));
    expect(panel()).toContainElement(connections);
    expect(panel()).not.toContainElement(await screen.findByText(VIEWER_TEXT.count(3)));
  });

  it('접속자 수가 404여도 방송 상세·시청자 수·채팅은 그대로다 (FE-D172)', async () => {
    let asked = 0;
    server.use(
      http.get('*/api/v1/broadcasts/:id/chats/connections', () => {
        asked += 1;
        return notFound();
      }),
    );
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5');
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    await connect(FakeWebSocket.instances[0]!);
    await waitFor(() => expect(asked).toBe(1));
    await advance(20_000);
    expect(asked).toBe(1);
    expect(screen.queryByText(T.notFound)).toBeNull();
    expect(screen.getByRole('heading', { name: '방송 5' })).toBeInTheDocument();
    expect(screen.getByText(VIEWER_TEXT.count(3))).toBeInTheDocument();
    expect(FakeWebSocket.instances[0]!.commands()).not.toContain('DISCONNECT');
  });

  it('상세 갱신과 LIVE·INTERRUPTED 전환에도 연결을 유지하고, 404면 패널을 없애고 연결을 정리한다', async () => {
    onDetail((n) => (n === 1 ? HttpResponse.json(body(5, live)) : n === 2 ? HttpResponse.json(body(5, interrupted('10:08:00'))) : notFound()));
    const { user } = renderApp('/broadcasts/5');
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    const socket = FakeWebSocket.instances[0]!;
    await connect(socket);
    await user.click(screen.getByRole('button', { name: T.refresh }));
    await untilIdle();
    expect(calls).toHaveLength(2);
    expect(FakeWebSocket.instances).toHaveLength(1);
    expect(socket.commands()).not.toContain('UNSUBSCRIBE');

    await user.click(screen.getByRole('button', { name: T.refresh }));
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(panel()).toBeNull();
    expect(socket.commands()).toContain('UNSUBSCRIBE');
  });

  it('방송을 바꾸면 이전 연결을 정리하고, 이전 방송의 늦은 기록 응답은 섞이지 않는다', async () => {
    const slow = deferred();
    server.use(
      http.get('*/api/v1/broadcasts/:id/chats', ({ params }) =>
        params.id === '5'
          ? slow.promise
          : HttpResponse.json({ items: [chatMessage(20, { broadcastId: 6, content: '여섯 번째 방송 채팅' })], nextCursor: null, hasNext: false }),
      ),
    );
    onDetail((_n, id) => HttpResponse.json(body(Number(id), live)));
    const { router } = renderApp('/broadcasts/5');
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    await connect(FakeWebSocket.instances[0]!);

    await act(() => router.navigate('/broadcasts/6'));
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(2));
    expect(FakeWebSocket.instances[0]!.commands()).toContain('UNSUBSCRIBE');
    await connect(FakeWebSocket.instances[1]!);
    slow.resolve(HttpResponse.json({ items: [chatMessage(10, { broadcastId: 5, content: '다섯 번째 방송 채팅' })], nextCursor: null, hasNext: false }));
    expect(await screen.findByText('여섯 번째 방송 채팅')).toBeInTheDocument();
    await settle();
    expect(screen.queryByText('다섯 번째 방송 채팅')).toBeNull();
  });

  it('비로그인은 이 방송으로 돌아오는 로그인 링크를 보고, 그 주소는 기존 검증을 통과한다', async () => {
    onDetail(() => HttpResponse.json(body(5, live)));
    const { router, user } = renderApp('/broadcasts/5?from=list');
    const link = await screen.findByRole('link', { name: C.login });
    const href = new URL(link.getAttribute('href')!, window.location.origin);
    expect(href.pathname).toBe('/login');
    expect(safeRedirect(href.searchParams.get('from'), window.location.origin)).toBe('/broadcasts/5?from=list');
    await user.click(link);
    expect(location(router)).toBe('/login?from=%2Fbroadcasts%2F5%3Ffrom%3Dlist');
  });

  // FE-T106·FE-D159: 실제 인증 어댑터·공통 Client·MemberProfileProvider로 연결 전 확인을 본다
  describe('로그인 상태', () => {
    const profile = (memberId = 7) =>
      HttpResponse.json({ memberId, accountType: 'LOCAL', username: 'u', email: 'u@example.com', emailVerified: true, nickname: '닉', role: 'USER', accountStatus: 'ACTIVE' });
    const unauthenticated = () => HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: PROBLEM });
    // 회원 불일치는 재인증 필요 표시를 브라우저 저장소에 남긴다(FE-D049). 다음 테스트로 넘기지 않는다
    afterEach(() => {
      sessionStorage.clear();
      localStorage.clear();
    });
    const queue = (socket: FakeWebSocket) => socket.sent.some((frame) => frame.includes('destination:/user/queue/errors'));

    /** 로그인 상태로 `/app`에 있다가 방송 상세로 간다. 그 뒤의 `/me` 응답을 next가 정한다(n은 1부터). */
    async function openLoggedIn(next: (n: number) => Response | Promise<Response>) {
      let armed = false;
      const counts = { me: 0, refresh: 0 };
      server.use(
        http.get(ME, () => {
          if (!armed) return profile();
          counts.me += 1;
          return next(counts.me);
        }),
        http.post(REFRESH, () => {
          counts.refresh += 1;
          return HttpResponse.json({ memberId: 7, role: 'USER', accessTokenExpiresAt: at('10:21:00') });
        }),
      );
      onDetail((_n, id) => HttpResponse.json(body(Number(id), live)));
      const fake = createFakeBroadcastChannelClass();
      const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
      const app = renderApp('/app', adapter);
      expect(await screen.findByText('닉')).toBeInTheDocument();
      await settle();
      armed = true;
      await act(() => app.router.navigate('/broadcasts/5'));
      return { ...app, counts };
    }

    it('회원 확인이 끝난 뒤 로그인 연결을 열고, LIVE면 입력할 수 있다', async () => {
      const slow = deferred();
      const { counts } = await openLoggedIn(() => slow.promise);
      await screen.findByRole('textbox', { name: C.input });
      await settle();
      expect(FakeWebSocket.instances).toHaveLength(0);
      slow.resolve(profile());
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      expect(queue(FakeWebSocket.instances[0]!)).toBe(true);
      expect(counts).toEqual({ me: 1, refresh: 0 });
      expect(screen.queryByText(C.connecting)).toBeNull();
    });

    it('만료됐으면 공통 절차로 한 번 갱신한 뒤 로그인 연결을 연다', async () => {
      const { counts } = await openLoggedIn((n) => (n <= 2 ? unauthenticated() : profile()));
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      expect(counts.refresh).toBe(1);
      expect(queue(FakeWebSocket.instances[0]!)).toBe(true);
    });

    it('일시적 오류면 로그인 상태를 유지하고 읽기 전용으로 연결한다', async () => {
      const { counts } = await openLoggedIn(serverError);
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      expect(queue(FakeWebSocket.instances[0]!)).toBe(false);
      expect(await screen.findByText(C.readOnlyUnchecked)).toBeInTheDocument();
      expect(counts.me).toBe(1);
      expect(screen.queryByText(C.loginRequired)).toBeNull();
      expect(counts.refresh).toBe(0);
    });

    it('다른 회원으로 바뀌었으면 기존 정책대로 인증을 끝내고 비로그인으로 연결한다', async () => {
      await openLoggedIn(() => profile(8));
      expect(await screen.findByText(C.loginRequired)).toBeInTheDocument();
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      expect(queue(FakeWebSocket.instances[0]!)).toBe(false);
    });

    it('확인 중에 방송을 바꾸면 이전 확인 응답으로 연결하지 않는다', async () => {
      const slow = deferred();
      const { router, counts } = await openLoggedIn((n) => (n === 1 ? slow.promise : profile()));
      await screen.findByRole('textbox', { name: C.input });
      // 방송 5의 확인 요청이 도착한 뒤에 옮긴다. 먼저 옮기면 방송 6의 요청이 첫 번째가 되어 끝나지 않는 응답을 받는다
      await waitFor(() => expect(counts.me).toBe(1));
      await act(() => router.navigate('/broadcasts/6'));
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      slow.resolve(profile());
      await settle();
      expect(FakeWebSocket.instances).toHaveLength(1);
      expect(FakeWebSocket.instances[0]!.headersOf('SUBSCRIBE').destination).toBe('/topic/chat/6');
    });

    it('첫 확인은 이번 진입의 것만 쓴다: 다른 방송으로 가면 다시 확인한다 (FE-D165)', async () => {
      const { router, counts } = await openLoggedIn(() => profile());
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      expect(counts.me).toBe(1);
      await act(() => router.navigate('/broadcasts/6'));
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(2));
      expect(counts.me).toBe(2);
    });

    it('끊긴 뒤 만료된 인증을 공통 절차로 갱신하고 로그인 연결로 돌아온다 (FE-D165)', async () => {
      const { counts } = await openLoggedIn((n) => (n === 2 || n === 3 ? unauthenticated() : profile()));
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      act(() => FakeWebSocket.instances[0]!.serverClose(1006));
      await advance(1_000);
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(2));
      await connect(FakeWebSocket.instances[1]!);
      expect(counts.refresh).toBe(1);
      expect(queue(FakeWebSocket.instances[1]!)).toBe(true);
    });

    it('방송 소유자는 다른 회원 메시지의 삭제 버튼을 본다', async () => {
      server.use(
        http.get('*/api/v1/broadcasts/:id/chats', () => HttpResponse.json({ items: [chatMessage(20, { broadcastId: 5 })], nextCursor: null, hasNext: false })),
      );
      await openLoggedIn(() => profile());
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
      await connect(FakeWebSocket.instances[0]!);
      expect(await screen.findByText('메시지 20')).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: C.deleteLabel('시청자') })).toBeNull();

      onDetail(() => HttpResponse.json(body(5, { ...live, ownerId: 7 })));
      await advance(DETAIL_POLL_MS);
      expect(await screen.findByRole('button', { name: C.deleteLabel('시청자') })).toBeInTheDocument();
    });
  });
});

// 후원 영역 안의 표시·갱신·오류는 DonationSection.test.tsx가 본다. 여기서는 상세 화면과의 연결만 본다.
describe('후원 영역 (FE-T117)', () => {
  const D = DONATION_TEXT.history;
  const section = () => screen.queryByRole('region', { name: D.title });
  let donationCalls: string[];
  /** 방송 ID별 후원 한 건. 목록·합계 응답은 바꿔 줄 수 있다. */
  function onDonations(list?: (id: string) => Response | Promise<Response>, summary?: () => Response) {
    donationCalls = [];
    server.use(
      http.get(DONATIONS, ({ params, request }) => {
        const id = String(params.id);
        donationCalls.push(`목록:${id}${new URL(request.url).search}`);
        return (
          list?.(id) ??
          HttpResponse.json({
            items: [{ donationId: 1, donorNickname: '후원자', amount: 5000, message: `방송 ${id} 응원`, completedAt: at('09:40:00') }],
            nextCursor: null,
            hasNext: false,
          })
        );
      }),
      http.get(DONATION_SUMMARY, ({ params }) => {
        donationCalls.push(`합계:${String(params.id)}`);
        return summary?.() ?? HttpResponse.json({ totalAmount: 5000, donationCount: 1 });
      }),
    );
  }

  it.each([
    ['LIVE', live],
    ['INTERRUPTED', interrupted('10:08:00')],
    ['ENDED', ended],
  ])('%s 방송의 방송 정보와 댓글 사이에 비로그인으로도 보인다', async (_status, over) => {
    onDonations();
    onDetail(() => HttpResponse.json(body(5, over)));
    renderApp('/broadcasts/5');
    expect(await screen.findByText('방송 5 응원')).toBeInTheDocument();
    expect(await screen.findByText(D.summary(5000, 1))).toBeInTheDocument();
    expect(donationCalls.sort()).toEqual(['목록:5', '합계:5']);
    const order = [screen.getByText('설명 5'), section()!, screen.getByRole('region', { name: COMMENT_TEXT.title })];
    expect([...order].sort((a, b) => (a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1))).toEqual(order);
  });

  it('READY 방송에는 보이지 않고 요청하지 않는다. LIVE로 바뀌면 조회한다', async () => {
    onDonations();
    onDetail((n) => HttpResponse.json(body(5, n === 1 ? {} : live)));
    renderApp('/broadcasts/5');
    expect(await screen.findByRole('region', { name: COMMENT_TEXT.title })).toBeInTheDocument();
    expect(section()).toBeNull();
    expect(donationCalls).toEqual([]);
    await advance(DETAIL_POLL_MS);
    expect(await screen.findByText('방송 5 응원')).toBeInTheDocument();
  });

  it('상세를 polling하고 새로고침해도 후원은 다시 조회하지 않고, 같은 방송의 완료 신호에는 다시 조회한다', async () => {
    const tabs = createFakeBroadcastChannelClass();
    vi.stubGlobal('BroadcastChannel', tabs.Channel);
    onDonations();
    onDetail(() => HttpResponse.json(body(5, live)));
    const { user } = renderApp('/broadcasts/5');
    await screen.findByText('방송 5 응원');
    await advance(DETAIL_POLL_MS * 2);
    await user.click(screen.getByRole('button', { name: T.refresh }));
    await settle();
    expect(calls.length).toBeGreaterThan(2);
    expect(donationCalls).toHaveLength(2);
    act(() => publishDonationCompleted(5));
    await waitFor(() => expect(donationCalls).toHaveLength(4));
  });

  it('후원 조회가 BROADCAST_NOT_FOUND면 화면 전체를 찾을 수 없음으로 바꾸고 상세 조회를 끝낸다', async () => {
    const slow = deferred();
    onDonations(() => slow.promise);
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5');
    await waitFor(() => expect(section()).not.toBeNull());
    slow.resolve(notFound());
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(section()).toBeNull();
    expect(screen.queryByRole('region', { name: COMMENT_TEXT.title })).toBeNull();
    const detailCalls = calls.length;
    await advance(DETAIL_POLL_MS * 2);
    expect(calls).toHaveLength(detailCalls);
  });

  it('후원 조회가 모두 실패해도 상세·채팅·댓글은 그대로이고 자동으로 다시 시도하지 않는다', async () => {
    onDonations(serverError, serverError);
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5');
    expect(await screen.findByText(D.loadError)).toBeInTheDocument();
    expect(await screen.findByText(D.summaryError)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: '방송 5' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: CHAT_TEXT.title })).toBeInTheDocument();
    expect(await screen.findByText(COMMENT_TEXT.empty)).toBeInTheDocument();
    expect(screen.queryByText(T.notFound)).toBeNull();
    await advance(DETAIL_POLL_MS * 2);
    expect(donationCalls).toHaveLength(2);
  });

  it('방송이 바뀌면 새 방송의 후원을 조회하고, 이전 방송의 늦은 BROADCAST_NOT_FOUND는 새 방송을 닫지 않는다', async () => {
    const slow = deferred();
    onDonations((id) => (id === '5' ? slow.promise : (undefined as unknown as Response)));
    onDetail((_n, id) => HttpResponse.json(body(Number(id), live)));
    const { router } = renderApp('/broadcasts/5');
    await waitFor(() => expect(donationCalls).toContain('목록:5'));
    await act(() => router.navigate('/broadcasts/6'));
    expect(await screen.findByText('방송 6 응원')).toBeInTheDocument();
    slow.resolve(notFound());
    await settle();
    expect(screen.queryByText(T.notFound)).toBeNull();
    expect(screen.getByText('방송 6 응원')).toBeInTheDocument();
  });
});

// 댓글 영역 안의 표시·페이지·오류는 CommentSection.test.tsx가 본다. 여기서는 상세 화면과의 연결과 댓글·채팅 공존 확인(FE-D180)만 본다.
describe('댓글 영역 (FE-T111)', () => {
  const C = COMMENT_TEXT;
  const section = () => screen.queryByRole('region', { name: C.title });
  const chatPanel = () => screen.queryByRole('region', { name: CHAT_TEXT.title });
  const commentPage = (broadcastId: number, page: number) => ({
    items: [
      {
        id: broadcastId * 10 + page,
        broadcastId,
        authorId: 3,
        authorNickname: '댓글 작성자',
        content: `방송 ${broadcastId} 댓글 ${page + 1}쪽`,
        createdAt: at('09:30:00'),
        updatedAt: at('09:30:00'),
      },
    ],
    page,
    size: 20,
    totalElements: 21,
    totalPages: 2,
  });
  function onComments(resolver: (id: string, page: number) => Response | Promise<Response> = (id, page) => HttpResponse.json(commentPage(Number(id), page))) {
    server.use(
      http.get(COMMENTS, ({ params, request }) => {
        const page = Number(new URL(request.url).searchParams.get('page'));
        commentCalls.push(`${String(params.id)}:${page}`);
        return resolver(String(params.id), page);
      }),
    );
  }
  async function connectChat() {
    await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(1));
    const socket = FakeWebSocket.instances[0]!;
    await act(async () => {
      socket.open();
      socket.receive(stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' }));
      socket.confirmSubscription();
    });
    await waitFor(() => expect(chatCalls).toEqual(['5']));
    return socket;
  }

  it.each([
    ['READY', {}],
    ['LIVE', live],
    ['INTERRUPTED', interrupted('10:08:00')],
    ['ENDED', ended],
  ])('%s 방송의 맨 아래(채팅·방송 정보 다음)에 비로그인으로도 보인다', async (_status, over) => {
    onComments();
    onDetail(() => HttpResponse.json(body(5, over)));
    renderApp('/broadcasts/5');
    expect(await screen.findByText('방송 5 댓글 1쪽')).toBeInTheDocument();
    expect(commentCalls).toEqual(['5:0']);
    const order = [chatPanel()!, screen.getByText('설명 5'), section()!];
    expect([...order].sort((a, b) => (a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING ? -1 : 1))).toEqual(order);
    expect(section()!.parentElement!.lastElementChild).toBe(section());
  });

  it('로그인한 사용자도 같은 댓글을 본다', async () => {
    onComments();
    onDetail(() => HttpResponse.json(body(5, live)));
    server.use(http.get(ME, () => HttpResponse.json({ memberId: 7, email: 'a@b.co', nickname: '닉', role: 'USER' })));
    renderApp('/broadcasts/5', { initialize: async () => ({ authenticated: true, principal: { memberId: 7, role: 'USER' } }) });
    expect(await screen.findByRole('textbox', { name: CHAT_TEXT.input })).toBeInTheDocument(); // 로그인 상태다
    expect(await screen.findByText('방송 5 댓글 1쪽')).toBeInTheDocument();
    expect(commentCalls).toEqual(['5:0']);
  });

  it('비로그인은 댓글에서도 이 방송으로 돌아오는 로그인 링크를 본다', async () => {
    onComments();
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5?from=list');
    expect(await screen.findByRole('link', { name: C.login })).toHaveAttribute('href', '/login?from=%2Fbroadcasts%2F5%3Ffrom%3Dlist');
  });

  // FE-T112: 쓰기 응답과 상세 화면의 연결. 쓰기 자체는 CommentSection.write.test.tsx가 본다
  async function writeComment(respond: () => Response | Promise<Response>) {
    document.cookie = 'XSRF-TOKEN=test-token; path=/';
    onComments();
    onDetail((_n, id) => HttpResponse.json(body(Number(id), live)));
    const posts: unknown[] = [];
    server.use(
      http.get(ME, () => HttpResponse.json({ memberId: 7, email: 'a@b.co', nickname: '닉', role: 'USER' })),
      http.post(COMMENTS, async ({ request }) => {
        posts.push(await request.json());
        return respond();
      }),
    );
    const view = renderApp('/broadcasts/5', { initialize: async () => ({ authenticated: true, principal: { memberId: 7, role: 'USER' } }) });
    await view.user.type(await screen.findByRole('textbox', { name: C.createInput }), '새 댓글');
    await view.user.click(screen.getByRole('button', { name: C.create }));
    await waitFor(() => expect(posts).toEqual([{ content: '새 댓글', expectedMemberId: 7 }]));
    return view;
  }

  it('댓글 작성이 BROADCAST_NOT_FOUND면 화면 전체를 찾을 수 없음으로 바꾼다', async () => {
    await writeComment(notFound);
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(section()).toBeNull();
  });

  it('방송이 바뀐 뒤에 온 이전 방송의 작성 응답은 새 방송의 입력과 화면을 바꾸지 않는다', async () => {
    const slow = deferred();
    const { router, user } = await writeComment(() => slow.promise);
    await act(() => router.navigate('/broadcasts/6'));
    await screen.findByText('방송 6 댓글 1쪽');
    await user.type(screen.getByRole('textbox', { name: C.createInput }), '여섯 번째 방송에 쓰는 글');
    slow.resolve(notFound());
    await settle();
    expect(screen.queryByText(T.notFound)).toBeNull();
    expect(screen.getByRole('textbox', { name: C.createInput })).toHaveValue('여섯 번째 방송에 쓰는 글');
    expect(commentCalls).toEqual(['5:0', '6:0']);
  });

  it('방송이 바뀌면 1페이지부터 조회하고, 이전 방송의 늦은 BROADCAST_NOT_FOUND는 새 방송을 닫지 않는다', async () => {
    const slow = deferred();
    onComments((id, page) => (id === '5' && page === 1 ? slow.promise : HttpResponse.json(commentPage(Number(id), page))));
    onDetail((_n, id) => HttpResponse.json(body(Number(id), live)));
    const { router, user } = renderApp('/broadcasts/5');
    await screen.findByText('방송 5 댓글 1쪽');
    await user.click(screen.getByRole('button', { name: C.next }));
    await waitFor(() => expect(commentCalls).toEqual(['5:0', '5:1']));

    await act(() => router.navigate('/broadcasts/6'));
    expect(await screen.findByText('방송 6 댓글 1쪽')).toBeInTheDocument();
    expect(commentCalls).toEqual(['5:0', '5:1', '6:0']);
    slow.resolve(notFound());
    await settle();
    expect(screen.queryByText(T.notFound)).toBeNull();
    expect(screen.getByText('방송 6 댓글 1쪽')).toBeInTheDocument();
  });

  it('댓글 조회가 BROADCAST_NOT_FOUND면 화면 전체를 찾을 수 없음으로 바꾸고 채팅·시청 연결과 조회를 끝낸다', async () => {
    const slow = deferred();
    onComments(() => slow.promise);
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5');
    const socket = await connectChat();
    await waitFor(() => expect(closes).toHaveLength(1));
    slow.resolve(notFound());
    expect(await screen.findByText(T.notFound)).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: '방송 5' })).toBeNull();
    expect(section()).toBeNull();
    // 화면이 바뀐 뒤에 effect 정리가 실행될 수 있어 연결 정리를 기다린다
    await waitFor(() => expect(socket.commands()).toContain('UNSUBSCRIBE'));
    expect(closes[0]).toHaveBeenCalled();
    const detailCalls = calls.length;
    await advance(20_000);
    expect(calls).toHaveLength(detailCalls);
  });

  it('댓글 조회가 실패해도 방송 상세와 채팅은 그대로 동작한다', async () => {
    onComments(serverError);
    onDetail(() => HttpResponse.json(body(5, live)));
    renderApp('/broadcasts/5');
    const socket = await connectChat();
    expect(await screen.findByText(C.loadError)).toBeInTheDocument();
    await act(async () =>
      socket.receive(
        stompFrame(
          'MESSAGE',
          { subscription: socket.headersOf('SUBSCRIBE').id!, 'message-id': 'n', destination: '/topic/chat/5' },
          JSON.stringify({ type: 'CHAT_MESSAGE', data: chatMessage(20, { broadcastId: 5, content: '댓글 오류 뒤에 온 채팅' }) }),
        ),
      ),
    );
    expect(await screen.findByText('댓글 오류 뒤에 온 채팅')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: '방송 5' })).toBeInTheDocument();
    expect(screen.queryByText(T.notFound)).toBeNull();
    expect(socket.commands()).not.toContain('UNSUBSCRIBE');
    await advance(20_000);
    expect(commentCalls).toEqual(['5:0']); // 자동으로 다시 시도하지 않는다
  });

  it('채팅 기록 조회가 실패하고 연결이 끊겨도 댓글을 보고 넘길 수 있다', async () => {
    server.use(
      http.get('*/api/v1/broadcasts/:id/chats', ({ params }) => {
        chatCalls.push(String(params.id));
        return serverError();
      }),
    );
    onComments();
    onDetail(() => HttpResponse.json(body(5, live)));
    const { user } = renderApp('/broadcasts/5');
    const socket = await connectChat();
    expect(await screen.findByText(CHAT_TEXT.latestFailed)).toBeInTheDocument();
    await act(async () => socket.serverClose(1006));
    expect(screen.getByText('방송 5 댓글 1쪽')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: C.next }));
    expect(await screen.findByText('방송 5 댓글 2쪽')).toBeInTheDocument();
    expect(commentCalls).toEqual(['5:0', '5:1']);
  });

  // RF-D029 (9): 댓글은 STOMP를 쓰지 않으므로 채팅 연결과는 방송 상태로만 만난다. 로그인 회원이 댓글을 쓰는 중에 채팅 쪽 사건이 와도 서로 섞이지 않는지 본다
  describe('채팅 사건과 댓글 쓰기 (FE-T111)', () => {
    async function writingWithChat(detail: (n: number) => Response, respond: () => Response | Promise<Response>) {
      onComments();
      onDetail(detail);
      const posts: unknown[] = [];
      server.use(
        http.get(ME, () => HttpResponse.json({ memberId: 7, email: 'a@b.co', nickname: '닉', role: 'USER' })),
        http.post(COMMENTS, async ({ request }) => {
          posts.push(await request.json());
          return respond();
        }),
      );
      const view = renderApp('/broadcasts/5', { initialize: async () => ({ authenticated: true, principal: { memberId: 7, role: 'USER' } }) });
      const socket = await connectChat();
      await view.user.type(await screen.findByRole('textbox', { name: C.createInput }), '쓰던 댓글');
      expect(commentCalls).toEqual(['5:0']);
      return { ...view, socket, posts };
    }
    const input = () => screen.getByRole('textbox', { name: C.createInput });
    const receive = (socket: FakeWebSocket, type: string, data: object) =>
      act(async () => {
        const subscribe = socket.sent.find((frame) => frame.startsWith('SUBSCRIBE') && frame.includes('destination:/topic/chat/5'))!;
        const id = /\nid:([^\n]+)/.exec(subscribe)![1]!;
        socket.receive(
          stompFrame(
            'MESSAGE',
            { subscription: id, 'message-id': 'n', destination: '/topic/chat/5' },
            JSON.stringify({ type, data: { broadcastId: 5, occurredAt: at('10:06:01'), ...data } }),
          ),
        );
      });

    it('채팅 알림으로 ENDED가 돼도 댓글 목록과 쓰던 내용을 유지하고 등록할 수 있다', async () => {
      const created = () => HttpResponse.json({ ...commentPage(5, 0).items[0], id: 99, authorId: 7, content: '쓰던 댓글' }, { status: 201 });
      const { socket, posts, user } = await writingWithChat((n) => HttpResponse.json(body(5, n === 1 ? live : ended)), created);
      await receive(socket, 'BROADCAST_STATUS_CHANGED', { status: 'ENDED' });
      await advance(SPREAD_MS);
      expect(await screen.findByText(T.statusChanged(T.status.ENDED))).toBeInTheDocument();
      await waitFor(() => expect(socket.commands()).toContain('DISCONNECT'));

      expect(screen.getByText('방송 5 댓글 1쪽')).toBeInTheDocument();
      expect(input()).toHaveValue('쓰던 댓글');
      expect(commentCalls).toEqual(['5:0']);
      await user.click(screen.getByRole('button', { name: C.create }));
      await waitFor(() => expect(posts).toEqual([{ content: '쓰던 댓글', expectedMemberId: 7 }]));
      await waitFor(() => expect(input()).toHaveValue(''));
      expect(screen.queryByText(T.notFound)).toBeNull();
    });

    it('댓글을 등록하는 중에 방송 삭제 알림이 오면 늦은 등록 응답이 화면을 되살리지 않는다', async () => {
      const slow = deferred();
      const { socket, posts, user } = await writingWithChat(() => HttpResponse.json(body(5, live)), () => slow.promise);
      await user.click(screen.getByRole('button', { name: C.create }));
      await waitFor(() => expect(posts).toHaveLength(1));
      await receive(socket, 'BROADCAST_DELETED', {});
      expect(screen.getByText(T.notFound)).toBeInTheDocument();
      expect(section()).toBeNull();
      const detailCalls = calls.length;

      slow.resolve(HttpResponse.json({ ...commentPage(5, 0).items[0], id: 99, authorId: 7, content: '쓰던 댓글' }, { status: 201 }));
      await settle();
      await advance(20_000);
      expect(screen.getByText(T.notFound)).toBeInTheDocument();
      expect(section()).toBeNull();
      expect(commentCalls).toEqual(['5:0']);
      expect(calls).toHaveLength(detailCalls);
    });

    it('채팅이 끊겼다 다시 연결돼도 댓글을 다시 조회하지 않고 쓰던 내용을 유지한다', async () => {
      const { socket } = await writingWithChat(() => HttpResponse.json(body(5, live)), serverError);
      await act(async () => socket.serverClose(1006));
      await advance(1_000);
      await waitFor(() => expect(FakeWebSocket.instances).toHaveLength(2));
      const next = FakeWebSocket.instances[1]!;
      await act(async () => {
        next.open();
        next.receive(stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' }));
        next.confirmSubscription();
      });
      await settle();
      expect(next.sent.filter((frame) => frame.startsWith('SUBSCRIBE') && frame.includes('destination:/topic/chat/5'))).toHaveLength(1);
      expect(commentCalls).toEqual(['5:0']);
      expect(input()).toHaveValue('쓰던 댓글');
    });
  });

  it('StrictMode의 이중 실행에도 살아 있는 채팅 구독은 하나다', async () => {
    onComments();
    onDetail(() => HttpResponse.json(body(5, live)));
    const router = createMemoryRouter(appRoutes, { initialEntries: ['/broadcasts/5'] });
    render(
      <StrictMode>
        <AppProviders router={router} adapter={unavailableAuthAdapter} client={apiClient} />
      </StrictMode>,
    );
    await screen.findByText('방송 5 댓글 1쪽');
    await waitFor(() => expect(FakeWebSocket.instances.length).toBeGreaterThan(0));
    await act(async () => {
      for (const socket of FakeWebSocket.instances) {
        socket.open();
        socket.receive(stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' }));
      }
    });
    await settle();
    const subscribed = FakeWebSocket.instances.filter((socket) => socket.commands().includes('SUBSCRIBE') && !socket.commands().includes('DISCONNECT'));
    expect(subscribed).toHaveLength(1);
  });
});

// FE-T130: 종료된 방송의 다시보기 진입점(FE-D247 (2)~(4))
describe('다시보기 링크', () => {
  let recordingCalls: string[];
  function onRecordings(resolver: (n: number, id: string) => Response) {
    recordingCalls = [];
    server.use(
      http.get(RECORDINGS, ({ params }) => {
        recordingCalls.push(String(params.id));
        return resolver(recordingCalls.length, String(params.id));
      }),
    );
  }
  const link = () => screen.findByRole('link', { name: '다시보기 보러 가기' });
  const check = () => screen.getByRole('button', { name: '다시 확인' });

  it('처음부터 종료된 방송이면 자동으로 한 번 조회해 링크를 보인다', async () => {
    onDetail(() => HttpResponse.json(body(5, ended)));
    onRecordings(() => HttpResponse.json(recordingPage([recording(9, { broadcastId: 5 })])));
    renderApp('/broadcasts/5');
    expect(await link()).toHaveAttribute('href', '/recordings/9');
    await advance(10 * 60_000);
    expect(recordingCalls).toEqual(['5']);
  });

  it('종료 전에는 조회하지 않고, 보고 있는 동안 종료되면 자동으로 조회한다', async () => {
    let over: Record<string, unknown> = live;
    onDetail(() => HttpResponse.json(body(5, over)));
    onRecordings(() => HttpResponse.json(recordingPage([recording(9, { broadcastId: 5 })])));
    renderApp('/broadcasts/5');
    await screen.findByText(T.status.LIVE);
    await untilIdle();
    expect(recordingCalls).toEqual([]);
    over = ended;
    await advance(DETAIL_POLL_MS);
    expect(await link()).toBeInTheDocument();
    expect(recordingCalls).toEqual(['5']);
  });

  it('아직 없으면 자동으로 되풀이하지 않고 다시 확인으로 조회한다', async () => {
    onDetail(() => HttpResponse.json(body(5, ended)));
    onRecordings((n) => HttpResponse.json(recordingPage(n === 1 ? [] : [recording(9, { broadcastId: 5 })])));
    const { user } = renderApp('/broadcasts/5');
    expect(await screen.findByText('아직 볼 수 있는 다시보기가 없습니다. 녹화를 처리하고 있거나 녹화되지 않은 방송일 수 있습니다.')).toBeInTheDocument();
    await advance(10 * 60_000);
    expect(recordingCalls).toHaveLength(1);
    await user.click(check());
    expect(await link()).toBeInTheDocument();
    expect(recordingCalls).toHaveLength(2);
  });

  it.each([
    ['서버 오류', () => problem(500, 'COMMON_INTERNAL_ERROR')],
    ['방송 없음', () => problem(404, 'BROADCAST_NOT_FOUND')],
  ])('조회가 실패해도 방송 정보·댓글·후원 내역은 그대로다: %s', async (_name, response) => {
    onDetail(() => HttpResponse.json(body(5, ended)));
    onRecordings(response);
    server.use(http.get(COMMENTS, () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })));
    renderApp('/broadcasts/5');
    expect(await screen.findByText('다시보기를 확인하지 못했습니다.')).toBeInTheDocument();
    expect(check()).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: '방송 5' })).toBeInTheDocument();
    expect(screen.getByText('설명 5')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: '후원 내역' })).toBeInTheDocument();
    expect(await screen.findByText(COMMENT_TEXT.empty)).toBeInTheDocument();
    expect(screen.queryByText(T.notFound)).toBeNull();
  });

  // FE-T131. 세부 동작은 ReplayLink.test.tsx가 본다
  it.each([
    ['방송자', 105, 1],
    ['다른 회원', 7, 0],
  ])('녹화 상태는 방송자의 화면만 조회하고, 실패해도 방송 상세는 그대로다: %s', async (_name, memberId, expected) => {
    let statusCalls = 0;
    onDetail(() => HttpResponse.json(body(5, ended)));
    onRecordings(() => HttpResponse.json(recordingPage([recording(9, { broadcastId: 5 })])));
    server.use(
      http.get('*/api/v1/broadcasts/5/recording/status', () => {
        statusCalls += 1;
        return problem(500, 'COMMON_INTERNAL_ERROR');
      }),
      http.get(ME, () => HttpResponse.json({ memberId, email: 'e@e.test', nickname: '회원', role: 'USER' })),
    );
    renderApp('/broadcasts/5', { initialize: async () => ({ authenticated: true, principal: { memberId, role: 'USER' } }) });
    expect(await link()).toBeInTheDocument();
    await settle();
    expect(statusCalls).toBe(expected);
    expect(screen.queryAllByText('녹화 상태를 확인하지 못했습니다.')).toHaveLength(expected);
    expect(screen.getByText('설명 5')).toBeInTheDocument();
    expect(recordingCalls).toEqual(['5']);
  });

  it('방송이 끝나기 전에는 방송자에게도 녹화 상태를 조회하지 않는다', async () => {
    let statusCalls = 0;
    onDetail(() => HttpResponse.json(body(5, live)));
    server.use(
      http.get('*/api/v1/broadcasts/5/recording/status', () => {
        statusCalls += 1;
        return HttpResponse.json(ownerStatus());
      }),
      http.get(ME, () => HttpResponse.json({ memberId: 105, email: 'e@e.test', nickname: '회원', role: 'USER' })),
    );
    renderApp('/broadcasts/5', { initialize: async () => ({ authenticated: true, principal: { memberId: 105, role: 'USER' } }) });
    await screen.findByText(T.status.LIVE);
    await settle();
    expect(statusCalls).toBe(0);
    expect(screen.queryByRole('region', { name: '다시보기' })).toBeNull();
  });
});
