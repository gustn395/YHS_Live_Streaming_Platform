import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AuthAdapter } from '../../features/auth/authAdapter';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { unavailableAuthAdapter } from '../../features/auth/unavailableAuthAdapter';
import { BROADCAST_DETAIL_TEXT } from '../../features/broadcast/broadcastText';
import { ReconnectCountdown } from '../../features/broadcast/ReconnectCountdown';
import { DETAIL_POLL_MS } from '../../features/broadcast/useBroadcastDetail';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T087~FE-T092: 공개 방송 상세(FE-D101~FE-D104). 실제 라우터·공통 Client로 띄우고 Backend 응답은 MSW로 재현한다.
// 시각·polling·카운트다운은 가짜 타이머(Date 포함)로 움직인다. 요청 수와 동시 요청 수로 중첩 여부를 본다.

const DETAIL = '*/api/v1/broadcasts/:id';
const LIST = '*/api/v1/broadcasts';
const ME = '*/api/v1/members/me';
const REFRESH = '*/api/v1/auth/refresh';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const T = BROADCAST_DETAIL_TEXT;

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
  vi.useFakeTimers({ shouldAdvanceTime: true });
  vi.setSystemTime(new Date(at('10:06:00')));
});

afterEach(() => {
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
  ])('%s는 배지 글자와 그 상태의 시각만 보이고 영상 영역은 없다', async (_, over, badge, times) => {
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
