import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import { BROADCAST_TEXT } from '../../features/broadcast/broadcastText';
import type { AuthAdapter } from '../../features/auth/authAdapter';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { unavailableAuthAdapter } from '../../features/auth/unavailableAuthAdapter';
import { ApiError } from '../../shared/api/apiError';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { LAYOUT_TEXT } from '../layout/layoutText';
import { appRoutes } from '../router';

// FE-T080~FE-T085: 공개 방송 목록 화면(FE-D093~FE-D096). 실제 라우터·공통 Client로 띄우고 Backend 응답은 MSW로 재현한다.

const LIST = '*/api/v1/broadcasts';
const ME = '*/api/v1/members/me';
const REFRESH = '*/api/v1/auth/refresh';
const PROBLEM = { 'Content-Type': 'application/problem+json' };

const item = (id: number, over: Record<string, unknown> = {}) => ({
  id,
  ownerId: 100 + id,
  ownerNickname: `방송자${id}`,
  title: `방송 ${id}`,
  status: 'LIVE',
  startedAt: '2026-12-04T10:00:00Z',
  interruptedAt: null,
  reconnectDeadlineAt: null,
  endedAt: null,
  createdAt: '2026-12-04T09:00:00Z',
  ...over,
});
const pageBody = (items: unknown[], page = 0, totalElements = items.length) => ({
  items,
  page,
  size: 20,
  totalElements,
  totalPages: Math.ceil(totalElements / 20),
});

interface Call {
  keyword: string | null;
  page: string | null;
}

/** 목록 요청마다 handler가 응답을 돌려줬을 때 풀리는 신호(요청 순서). onList가 새로 채운다. */
let handled: Promise<void>[] = [];

/** 목록 요청을 기록하고 resolver의 응답을 돌려준다. */
function onList(resolver: (call: Call) => Response | Promise<Response>) {
  const calls: Call[] = [];
  handled = [];
  server.use(
    http.get(LIST, ({ request }) => {
      const url = new URL(request.url);
      const call = { keyword: url.searchParams.get('keyword'), page: url.searchParams.get('page') };
      calls.push(call);
      const response = Promise.resolve(resolver(call));
      handled.push(response.then(noop, noop));
      return response;
    }),
  );
  return calls;
}

const noop = () => undefined;

/**
 * 공통 Client의 목록 요청이 끝날 때(성공·실패·abort) 풀리는 신호를 요청 순서대로 모은다. 다른 경로 요청은 세지 않는다
 * (spy는 restoreMocks로 테스트마다 복원).
 */
function trackClientRequests() {
  const settled: Promise<void>[] = [];
  const original = apiClient.request.bind(apiClient);
  vi.spyOn(apiClient, 'request').mockImplementation(((...args: Parameters<typeof apiClient.request>) => {
    const pending = original(...args);
    if (args[0].path === '/v1/broadcasts') settled.push(pending.then(noop, noop));
    return pending;
  }) as typeof apiClient.request);
  return settled;
}

/**
 * index번째 목록 요청이 서버(handler)의 응답 반환과 공통 Client의 종료(abort된 요청은 abort 시점) 둘 다 끝날 때까지 기다리고
 * React 반영을 마친다. 고정 시간 대기 대신 이 신호 뒤에 "늦은 응답이 반영되지 않았다"를 단언한다.
 * abort가 빠지면 Client 종료가 응답 처리 뒤로 밀리므로, 반영 방어가 없을 때 단언이 실패한다(변이 확인).
 */
async function untilListSettled(settled: Promise<void>[], index: number) {
  await waitFor(() => expect(handled.length).toBeGreaterThan(index));
  await waitFor(() => expect(settled.length).toBeGreaterThan(index));
  await act(async () => {
    await handled[index];
    await settled[index];
  });
}

function deferred() {
  let resolve!: () => void;
  const promise = new Promise<void>((r) => (resolve = r));
  return { promise, resolve };
}

function renderApp(path: string, adapter: AuthAdapter<unknown> = unavailableAuthAdapter) {
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(<AppProviders router={router} adapter={adapter} client={apiClient} />);
  return { router, user: userEvent.setup() };
}

const searchBox = () => screen.getByRole('searchbox', { name: BROADCAST_TEXT.searchLabel });
const location = (router: ReturnType<typeof createMemoryRouter>) => router.state.location.pathname + router.state.location.search;

describe('목록 조회·표시 (FE-T080)', () => {
  it('비로그인으로 목록을 1건 조회하고 제목·닉네임·상태 배지·시작 시각을 응답 순서대로 보인다', async () => {
    const interrupted = item(2, { status: 'INTERRUPTED', interruptedAt: '2026-12-04T10:05:00Z', reconnectDeadlineAt: '2026-12-04T10:08:00Z' });
    const calls = onList(() => HttpResponse.json(pageBody([item(1), interrupted])));
    renderApp('/broadcasts');

    const rows = await screen.findAllByRole('listitem');
    expect(rows).toHaveLength(2);
    expect(within(rows[0]!).getByText('방송 1')).toBeInTheDocument();
    expect(within(rows[0]!).getByText('방송자1')).toBeInTheDocument();
    expect(within(rows[0]!).getByText(BROADCAST_TEXT.status.LIVE)).toBeInTheDocument();
    expect(within(rows[1]!).getByText(BROADCAST_TEXT.status.INTERRUPTED)).toBeInTheDocument();
    expect(rows[0]!.querySelector('time')?.getAttribute('dateTime')).toBe('2026-12-04T10:00:00Z');
    expect(within(rows[0]!).getByRole('link', { name: '방송 1' })).toHaveAttribute('href', '/broadcasts/1'); // 제목은 상세 링크(FE-D101 (3))
    expect(calls).toEqual([{ keyword: null, page: '0' }]);
  });

  it('새로고침은 같은 조건으로 1건 다시 조회하고 URL 기록을 늘리지 않는다', async () => {
    const calls = onList(() => HttpResponse.json(pageBody([item(1)])));
    const { router, user } = renderApp('/broadcasts?keyword=abc');
    await screen.findByText('방송 1');

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.refresh }));
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[1]).toEqual({ keyword: 'abc', page: '0' });
    expect(router.state.historyAction).toBe('POP');
  });

  it('같은 URL을 다시 조회하는 동안 마지막 목록을 busy로 두고, 응답 전에 다시 누르면 앞선 회차 응답은 반영하지 않는다', async () => {
    const gates: Array<ReturnType<typeof deferred>> = [];
    let served = 0;
    const calls = onList(async () => {
      const n = served++;
      if (n > 0) {
        const gate = deferred();
        gates.push(gate);
        await gate.promise;
      }
      return HttpResponse.json(pageBody([item(n + 1)]));
    });
    const settled = trackClientRequests();
    const { router, user } = renderApp('/broadcasts');
    await screen.findByText('방송 1');

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.refresh }));
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.loading);
    expect(screen.getByRole('list')).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByText('방송 1')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.refresh })); // 응답 전 한 번 더
    await waitFor(() => expect(calls).toHaveLength(3));
    gates[0]?.resolve(); // 앞선 회차(방송 2)는 같은 URL이어도 버린다
    await untilListSettled(settled, 1);
    expect(screen.queryByText('방송 2')).not.toBeInTheDocument();
    expect(screen.getByRole('list')).toHaveAttribute('aria-busy', 'true');

    gates[1]?.resolve();
    expect(await screen.findByText('방송 3')).toBeInTheDocument();
    expect(screen.getByRole('list')).not.toHaveAttribute('aria-busy', 'true');
    expect(screen.getByRole('status')).toHaveTextContent('');
    expect(location(router)).toBe('/broadcasts');
  });

  it('LIVE·INTERRUPTED가 아닌 status가 오면 형식 오류로 안내한다', async () => {
    onList(() => HttpResponse.json(pageBody([item(1, { status: 'ENDED' })])));
    renderApp('/broadcasts');
    expect(await screen.findByText(BROADCAST_TEXT.loadError)).toBeInTheDocument();
    expect(screen.queryByText('방송 1')).not.toBeInTheDocument();
  });
});

describe('검색 (FE-T081)', () => {
  it('입력만으로는 요청하지 않고, Enter로 제출하면 strip한 검색어로 1페이지를 push 이동·조회한다', async () => {
    const calls = onList(({ page }) => HttpResponse.json(pageBody([item(1)], Number(page), 41)));
    const { router, user } = renderApp('/broadcasts?page=3');
    await waitFor(() => expect(calls).toHaveLength(1));

    await user.type(searchBox(), '  개발 라이브　');
    expect(calls).toHaveLength(1);
    await user.keyboard('{Enter}');

    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[1]).toEqual({ keyword: '개발 라이브', page: '0' });
    expect(router.state.historyAction).toBe('PUSH');
    expect(new URLSearchParams(router.state.location.search).get('keyword')).toBe('개발 라이브');
    expect(new URLSearchParams(router.state.location.search).has('page')).toBe(false);
  });

  it('규칙을 어긴 검색어는 요청하지 않고 입력 칸에 오류를 연결한다', async () => {
    const calls = onList(() => HttpResponse.json(pageBody([item(1)])));
    const { router, user } = renderApp('/broadcasts');
    await screen.findByText('방송 1');

    await user.type(searchBox(), `a${'b'.repeat(150)}`);
    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.search }));

    expect(searchBox()).toHaveAttribute('aria-invalid', 'true');
    expect(searchBox()).toHaveAccessibleDescription(BROADCAST_TEXT.invalidKeyword);
    expect(screen.getByRole('alert')).toHaveTextContent(BROADCAST_TEXT.invalidKeyword); // FE-D028 오류 요약
    expect(searchBox()).toHaveFocus();
    expect(calls).toHaveLength(1);
    expect(location(router)).toBe('/broadcasts');
    expect(screen.getByText('방송 1')).toBeInTheDocument(); // 기존 목록은 그대로
  });

  it('서버 400 COMMON_INVALID_INPUT도 같은 입력 오류로 안내한다', async () => {
    onList(() => HttpResponse.json({ status: 400, code: 'COMMON_INVALID_INPUT' }, { status: 400, headers: PROBLEM }));
    renderApp('/broadcasts?keyword=abc');
    await waitFor(() => expect(searchBox()).toHaveAttribute('aria-invalid', 'true'));
    expect(searchBox()).toHaveAccessibleDescription(BROADCAST_TEXT.invalidKeyword);
    expect(screen.getByRole('alert')).toHaveTextContent(BROADCAST_TEXT.invalidKeyword);
    await waitFor(() => expect(searchBox()).toHaveFocus()); // 포커스는 커밋 뒤 effect에서 옮겨지므로 기다린다
    expect(screen.queryByRole('button', { name: BROADCAST_TEXT.retry })).not.toBeInTheDocument();
  });

  it('서버 400 뒤 고치다 같은 검색어로 다시 제출해도 다시 받은 400을 보이고, 다시 고치면 숨긴다', async () => {
    const calls = onList(() => HttpResponse.json({ status: 400, code: 'COMMON_INVALID_INPUT' }, { status: 400, headers: PROBLEM }));
    const { user } = renderApp('/broadcasts?keyword=abc');
    await waitFor(() => expect(searchBox()).toHaveAttribute('aria-invalid', 'true'));

    await user.type(searchBox(), 'x{Backspace}'); // 고쳤다가 같은 검색어로 되돌림
    expect(searchBox()).toHaveAttribute('aria-invalid', 'false');
    await user.keyboard('{Enter}');
    await waitFor(() => expect(calls).toHaveLength(2));
    await waitFor(() => expect(searchBox()).toHaveAttribute('aria-invalid', 'true'));
    expect(screen.getByRole('alert')).toHaveTextContent(BROADCAST_TEXT.invalidKeyword);
    await waitFor(() => expect(searchBox()).toHaveFocus());

    await user.type(searchBox(), 'd');
    expect(searchBox()).toHaveAttribute('aria-invalid', 'false');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('서버 400 뒤 다른 검색어를 제출하면 이전 400 오류를 다시 띄우지 않는다', async () => {
    const calls = onList(({ keyword }) =>
      keyword === 'abc' ? HttpResponse.json({ status: 400, code: 'COMMON_INVALID_INPUT' }, { status: 400, headers: PROBLEM }) : HttpResponse.json(pageBody([item(1)])),
    );
    const { user } = renderApp('/broadcasts?keyword=abc');
    await waitFor(() => expect(searchBox()).toHaveAttribute('aria-invalid', 'true'));
    await user.type(searchBox(), 'd');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    const inserted: Element[] = []; // 한 번의 렌더라도 alert가 다시 붙으면 기록
    const observer = new MutationObserver((records) => {
      for (const record of records)
        for (const node of record.addedNodes) if (node instanceof Element && (node.matches('[role="alert"]') || node.querySelector('[role="alert"]'))) inserted.push(node);
    });
    observer.observe(document.body, { childList: true, subtree: true });
    await user.keyboard('{Enter}');
    expect(await screen.findByText('방송 1')).toBeInTheDocument();
    observer.disconnect();
    expect(calls.map((call) => call.keyword)).toEqual(['abc', 'abcd']);
    expect(inserted).toHaveLength(0);
  });

  it('공백만 제출하면 검색을 해제한다', async () => {
    const calls = onList(() => HttpResponse.json(pageBody([item(1)])));
    const { router, user } = renderApp('/broadcasts?keyword=abc');
    await screen.findByText('방송 1');

    await user.clear(searchBox());
    await user.type(searchBox(), '   {Enter}');
    await waitFor(() => expect(location(router)).toBe('/broadcasts'));
    await waitFor(() => expect(calls.at(-1)).toEqual({ keyword: null, page: '0' }));
  });
});

describe('페이징·URL (FE-T082)', () => {
  const twentyItems = (start: number) => Array.from({ length: 20 }, (_, i) => item(start + i));

  it('이전·다음은 push 이동하고 n / N을 보이며 끝에서 비활성, 뒤로 가기는 이전 조건을 다시 보인다', async () => {
    const calls = onList(({ page }) => HttpResponse.json(pageBody(twentyItems(Number(page) * 20 + 1), Number(page), 45)));
    const { router, user } = renderApp('/broadcasts?keyword=k');
    expect(await screen.findByText(BROADCAST_TEXT.pageStatus(1, 3))).toBeInTheDocument();
    // 비활성은 aria-disabled로 표시한다. disabled로 바꾸면 누른 버튼의 포커스가 사라진다(FE-D098 (1))
    expect(screen.getByRole('button', { name: BROADCAST_TEXT.prev })).toHaveAttribute('aria-disabled', 'true');
    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.prev }));
    expect(calls).toHaveLength(1);

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.next }));
    expect(await screen.findByText(BROADCAST_TEXT.pageStatus(2, 3))).toBeInTheDocument();
    expect(screen.getByRole('button', { name: BROADCAST_TEXT.next })).toHaveFocus();
    expect(router.state.historyAction).toBe('PUSH');
    expect(new URLSearchParams(router.state.location.search).get('page')).toBe('2');
    expect(calls.at(-1)).toEqual({ keyword: 'k', page: '1' });

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.next }));
    expect(await screen.findByText(BROADCAST_TEXT.pageStatus(3, 3))).toBeInTheDocument();
    expect(screen.getByRole('button', { name: BROADCAST_TEXT.next })).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByRole('button', { name: BROADCAST_TEXT.next })).toHaveFocus();

    await act(() => router.navigate(-1));
    expect(await screen.findByText(BROADCAST_TEXT.pageStatus(2, 3))).toBeInTheDocument();
    expect(calls.at(-1)).toEqual({ keyword: 'k', page: '1' });
    expect(searchBox()).toHaveValue('k');
  });

  it('조회 중에는 마지막 성공 응답의 목록·페이지 표시를 busy로 남기고, 연속 이동은 URL 기준으로 이어지며 마지막 요청 결과만 보인다', async () => {
    const gates = new Map<string, ReturnType<typeof deferred>>();
    const calls = onList(async ({ page }) => {
      if (page !== '0') {
        const gate = deferred();
        gates.set(page ?? '', gate);
        await gate.promise;
      }
      return HttpResponse.json(pageBody(twentyItems(Number(page) * 20 + 1), Number(page), 45));
    });
    const settled = trackClientRequests();
    const { router, user } = renderApp('/broadcasts');
    expect(await screen.findByText(BROADCAST_TEXT.pageStatus(1, 3))).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.next }));
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.loading);
    expect(screen.getByRole('list')).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByText('방송 1')).toBeInTheDocument(); // 마지막 성공 응답(1페이지)
    expect(screen.getByText(BROADCAST_TEXT.pageStatus(1, 3))).toBeInTheDocument();
    expect(screen.getByRole('button', { name: BROADCAST_TEXT.next })).toHaveFocus();

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.next })); // 응답 전 한 번 더
    await waitFor(() => expect(calls).toHaveLength(3));
    expect(new URLSearchParams(router.state.location.search).get('page')).toBe('3');
    expect(calls.at(-1)).toEqual({ keyword: null, page: '2' });

    gates.get('1')?.resolve(); // 늦게 온 2페이지 응답은 버린다
    await untilListSettled(settled, 1);
    expect(screen.queryByText('방송 21')).not.toBeInTheDocument();
    expect(screen.getByText('방송 1')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.loading);
    gates.get('2')?.resolve();
    expect(await screen.findByText(BROADCAST_TEXT.pageStatus(3, 3))).toBeInTheDocument();
    expect(screen.getByText('방송 41')).toBeInTheDocument();
    expect(screen.getByRole('list')).not.toHaveAttribute('aria-busy', 'true');
    expect(screen.getByRole('status')).toHaveTextContent('');
    expect(screen.getByRole('button', { name: BROADCAST_TEXT.next })).toHaveFocus();
  });

  it('이동한 페이지 조회가 실패하면 이전 목록을 지우고 오류를 보이며 포커스를 다시 시도로 옮긴다', async () => {
    const calls = onList(({ page }) =>
      page === '0' ? HttpResponse.json(pageBody(twentyItems(1), 0, 45)) : HttpResponse.json({ status: 500, code: 'COMMON_INTERNAL_ERROR' }, { status: 500, headers: PROBLEM }),
    );
    const { user } = renderApp('/broadcasts');
    expect(await screen.findByText(BROADCAST_TEXT.pageStatus(1, 3))).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.next }));
    expect(await screen.findByText(BROADCAST_TEXT.loadError)).toBeInTheDocument();
    expect(screen.queryByText('방송 1')).not.toBeInTheDocument(); // URL(2페이지)과 다른 목록을 남기지 않는다
    expect(screen.queryByText(BROADCAST_TEXT.pageStatus(1, 3))).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: BROADCAST_TEXT.retry })).toHaveFocus();
    expect(calls).toHaveLength(2);
  });

  it('잘못된 page·keyword는 replace로 정규화한 뒤에만 조회한다', async () => {
    const calls = onList(() => HttpResponse.json(pageBody([item(1)])));
    const { router } = renderApp(`/broadcasts?keyword=%20&page=1.5`);
    await waitFor(() => expect(location(router)).toBe('/broadcasts'));
    expect(router.state.historyAction).toBe('REPLACE');
    await screen.findByText('방송 1');
    expect(calls).toEqual([{ keyword: null, page: '0' }]);
  });

  it('page=02는 page=2로 replace 정규화한 뒤 2페이지만 조회한다', async () => {
    const calls = onList(({ page }) => HttpResponse.json(pageBody([item(21)], Number(page), 21)));
    const { router } = renderApp('/broadcasts?page=02');
    await waitFor(() => expect(location(router)).toBe('/broadcasts?page=2'));
    expect(router.state.historyAction).toBe('REPLACE');
    await screen.findByText('방송 21');
    expect(calls).toEqual([{ keyword: null, page: '1' }]);
  });

  it('범위를 넘은 빈 페이지면 목록이 바뀌었다고 안내하고 1페이지 링크를 보인다', async () => {
    onList(({ page }) => HttpResponse.json(page === '4' ? pageBody([], 4, 3) : pageBody([item(1)], 0)));
    const { router, user } = renderApp('/broadcasts?keyword=k&page=5');
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.pageOutOfRange));
    expect(screen.getAllByText(BROADCAST_TEXT.pageOutOfRange)).toEqual([screen.getByRole('status')]);
    await user.click(screen.getByRole('link', { name: BROADCAST_TEXT.firstPage }));
    await waitFor(() => expect(location(router)).toBe('/broadcasts?keyword=k'));
    expect(await screen.findByText('방송 1')).toBeInTheDocument();
  });
});

describe('오류·빈 결과 (FE-T083)', () => {
  const failures: Array<[string, () => Response]> = [
    ['500', () => HttpResponse.json({ status: 500, code: 'COMMON_INTERNAL_ERROR' }, { status: 500, headers: PROBLEM })],
    ['503', () => new HttpResponse(null, { status: 503 })],
    ['401', () => HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: PROBLEM })],
    ['403', () => HttpResponse.json({ status: 403, code: 'AUTH_FORBIDDEN' }, { status: 403, headers: PROBLEM })],
    ['network', () => HttpResponse.error()],
    ['형식 오류', () => HttpResponse.json({ items: 'x' })],
  ];

  it.each(failures)('%s면 오류 안내와 다시 시도를 보이고 자동 재요청하지 않는다. 다시 시도는 같은 조건으로 1건', async (_, failure) => {
    let fail = true;
    const calls = onList(() => (fail ? failure() : HttpResponse.json(pageBody([item(1)], 1, 21))));
    const { user } = renderApp('/broadcasts?keyword=k&page=2');
    expect(await screen.findByText(BROADCAST_TEXT.loadError)).toBeInTheDocument();
    expect(calls).toHaveLength(1);

    fail = false;
    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.retry }));
    expect(await screen.findByText('방송 1')).toBeInTheDocument();
    expect(calls).toEqual([
      { keyword: 'k', page: '1' },
      { keyword: 'k', page: '1' },
    ]);
  });

  it('timeout이면 같은 오류 안내와 다시 시도를 보인다', async () => {
    const spy = vi.spyOn(apiClient, 'request').mockRejectedValueOnce(new ApiError({ kind: 'timeout' }));
    const calls = onList(() => HttpResponse.json(pageBody([item(1)])));
    const { user } = renderApp('/broadcasts');
    expect(await screen.findByText(BROADCAST_TEXT.loadError)).toBeInTheDocument();
    expect(calls).toHaveLength(0);
    await user.click(screen.getByRole('button', { name: BROADCAST_TEXT.retry }));
    expect(await screen.findByText('방송 1')).toBeInTheDocument();
    expect(calls).toHaveLength(1);
    spy.mockRestore();
  });

  it('로그인 상태에서 목록 401을 받아도 Refresh·/me 요청 없이 인증 상태가 그대로다(none 범위)', async () => {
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
    onList(() => HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: PROBLEM }));
    const fake = createFakeBroadcastChannelClass();
    const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
    const { router } = renderApp('/broadcasts', adapter);
    await waitFor(() => expect(meCalls).toBe(1));
    expect(await screen.findByText(BROADCAST_TEXT.loadError)).toBeInTheDocument();
    expect(refreshCalls).toBe(0);
    expect(meCalls).toBe(1);

    await act(() => router.navigate('/app'));
    expect(await screen.findByRole('button', { name: '로그아웃' })).toBeInTheDocument(); // 여전히 인증됨
  });

  it('결과가 없으면 검색어 유무로 문구를 구분해 상주 status 영역으로 알리고, 그 문장은 화면에 한 번만 있다', async () => {
    onList(() => HttpResponse.json(pageBody([])));
    const { user } = renderApp('/broadcasts');
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.emptyAll));
    expect(screen.getAllByText(BROADCAST_TEXT.emptyAll)).toEqual([screen.getByRole('status')]);
    expect(screen.queryByText(BROADCAST_TEXT.pageStatus(1, 0))).not.toBeInTheDocument();

    await user.type(searchBox(), 'none{Enter}');
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.emptySearch));
  });

  it('결과가 있으면 status 영역은 비어 있다', async () => {
    onList(() => HttpResponse.json(pageBody([item(1)])));
    renderApp('/broadcasts');
    await screen.findByText('방송 1');
    expect(screen.getByRole('status')).toHaveTextContent('');
  });
});

describe('늦은 응답 무시 (FE-T084)', () => {
  it('늦게 도착한 이전 검색의 성공 응답은 최신 결과를 덮어쓰지 않는다', async () => {
    const slow = deferred();
    const calls = onList(async ({ keyword }) => {
      if (keyword === 'old') await slow.promise;
      return HttpResponse.json(pageBody([item(keyword === 'old' ? 1 : 2)]));
    });
    const settled = trackClientRequests();
    const { user } = renderApp('/broadcasts?keyword=old');
    await waitFor(() => expect(calls).toHaveLength(1)); // 이전 요청이 실제로 나간 뒤 검색
    await user.clear(searchBox());
    await user.type(searchBox(), 'new{Enter}');
    expect(await screen.findByText('방송 2')).toBeInTheDocument();

    slow.resolve();
    await untilListSettled(settled, 0);
    expect(screen.getByText('방송 2')).toBeInTheDocument();
    expect(screen.queryByText('방송 1')).not.toBeInTheDocument();
  });

  it('최신 요청이 진행 중일 때 이전 요청의 실패·종료는 오류 표시나 로딩 종료로 반영되지 않는다', async () => {
    const oldGate = deferred();
    const newGate = deferred();
    const calls = onList(async ({ page }) => {
      if (page === '0') {
        await oldGate.promise;
        return HttpResponse.json({ status: 500, code: 'COMMON_INTERNAL_ERROR' }, { status: 500, headers: PROBLEM });
      }
      await newGate.promise;
      return HttpResponse.json(pageBody([item(21)], 1, 21));
    });
    const settled = trackClientRequests();
    const { router } = renderApp('/broadcasts');
    await waitFor(() => expect(calls).toHaveLength(1)); // 이전 요청이 실제로 나간 뒤 이동
    await act(() => router.navigate('/broadcasts?page=2'));
    await waitFor(() => expect(calls).toHaveLength(2));
    oldGate.resolve();
    await untilListSettled(settled, 0);
    expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.loading);
    expect(screen.queryByText(BROADCAST_TEXT.loadError)).not.toBeInTheDocument();

    newGate.resolve();
    expect(await screen.findByText('방송 21')).toBeInTheDocument();
    expect(screen.queryByText(BROADCAST_TEXT.loadError)).not.toBeInTheDocument();
  });

  it('화면을 떠난 뒤 도착한 응답은 반영하지 않는다', async () => {
    const gate = deferred();
    const calls = onList(async () => {
      await gate.promise;
      return HttpResponse.json(pageBody([item(1)]));
    });
    const settled = trackClientRequests();
    const { router } = renderApp('/broadcasts');
    await waitFor(() => expect(calls).toHaveLength(1)); // 요청이 실제로 나간 뒤 이탈
    await act(() => router.navigate('/'));
    gate.resolve();
    await untilListSettled(settled, 0);
    expect(screen.getByRole('heading', { name: 'YHS Live Streaming' })).toBeInTheDocument();
    expect(screen.queryByText('방송 1')).not.toBeInTheDocument();
  });
});

// FE-T122: 캐시 재사용(RF-D023 (3), DQ1). 다시 들어오면 받아 둔 목록을 바로 busy로 보이고 1회만 다시 조회한다
describe('다시 들어올 때 캐시 (FE-T122)', () => {
  it('같은 조건으로 다시 들어오면 이전 목록을 busy로 바로 보이고, 1회 다시 조회한 결과로 바꾼다', async () => {
    const gate = deferred();
    let served = 0;
    const calls = onList(async () => {
      const n = served++;
      if (n > 0) await gate.promise;
      return HttpResponse.json(pageBody([item(n + 1)]));
    });
    const { router } = renderApp('/broadcasts?keyword=a');
    await screen.findByText('방송 1');

    await act(() => router.navigate('/'));
    await act(() => router.navigate(-1));

    expect(screen.getByText('방송 1')).toBeInTheDocument();
    expect(screen.getByRole('list')).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByRole('status')).toHaveTextContent(BROADCAST_TEXT.loading);
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[1]).toEqual({ keyword: 'a', page: '0' });

    gate.resolve();
    expect(await screen.findByText('방송 2')).toBeInTheDocument();
    expect(screen.queryByText('방송 1')).not.toBeInTheDocument();
    expect(screen.getByRole('list')).not.toHaveAttribute('aria-busy', 'true');
    expect(calls).toHaveLength(2);
  });

  it('다른 조건으로 들어오면 그 조건의 캐시가 없으므로 이전 목록을 보이지 않는다', async () => {
    onList(({ keyword }) => HttpResponse.json(pageBody([item(keyword === 'b' ? 2 : 1)])));
    const { router } = renderApp('/broadcasts?keyword=a');
    await screen.findByText('방송 1');

    await act(() => router.navigate('/'));
    await act(() => router.navigate('/broadcasts?keyword=b'));

    expect(screen.queryByText('방송 1')).not.toBeInTheDocument();
    expect(await screen.findByText('방송 2')).toBeInTheDocument();
  });
});

describe('진입 링크 (FE-T085)', () => {
  it('첫 화면의 방송 보기 링크로 /broadcasts에 간다', async () => {
    onList(() => HttpResponse.json(pageBody([item(1)])));
    const { router, user } = renderApp('/');
    await user.click(await screen.findByRole('link', { name: LAYOUT_TEXT.broadcastsLink }));
    await waitFor(() => expect(location(router)).toBe('/broadcasts'));
    expect(await screen.findByText('방송 1')).toBeInTheDocument();
  });

  it('로그인 뒤 홈과 앱 Header에 방송 보기·다시보기 링크가 있다', async () => {
    server.use(http.get(ME, () => HttpResponse.json({ memberId: 7, accountType: 'LOCAL', username: 'u', email: 'u@example.com', emailVerified: true, nickname: '닉', role: 'USER', accountStatus: 'ACTIVE' })));
    const fake = createFakeBroadcastChannelClass();
    const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
    renderApp('/app', adapter);
    await screen.findByRole('button', { name: '로그아웃' });
    const links = screen.getAllByRole('link', { name: LAYOUT_TEXT.broadcastsLink });
    expect(links).toHaveLength(2);
    links.forEach((link) => expect(link).toHaveAttribute('href', '/broadcasts'));
    expect(within(screen.getByRole('banner')).getByRole('link', { name: LAYOUT_TEXT.broadcastsLink })).toBeInTheDocument();
    // 다시보기 링크도 두 곳에 있다(FE-D247 (1))
    const recordings = screen.getAllByRole('link', { name: '다시보기' });
    expect(recordings).toHaveLength(2);
    recordings.forEach((link) => expect(link).toHaveAttribute('href', '/recordings'));
    expect(within(screen.getByRole('banner')).getByRole('link', { name: '다시보기' })).toBeInTheDocument();
  });

  it('인증 초기화가 끝나지 않아도 공통 Header 없이 목록을 보인다', async () => {
    const initGate = deferred();
    const pendingAdapter: AuthAdapter<unknown> = { initialize: () => initGate.promise.then(() => ({ authenticated: false })) };
    onList(() => HttpResponse.json(pageBody([item(1)])));
    renderApp('/broadcasts', pendingAdapter);
    expect(await screen.findByText('방송 1')).toBeInTheDocument();
    expect(screen.queryByRole('banner')).not.toBeInTheDocument();
    initGate.resolve();
  });
});
