import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StrictMode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { createQueryClient } from '../../shared/query/queryClient';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import type { BroadcastStatus } from '../broadcast';
import { DonationSection } from './DonationSection';
import { publishDonationCompleted } from './donationSignal';
import { DONATION_TEXT } from './donationText';
import type { DonationSummary, PublicDonation, PublicDonationPage } from './publicDonationApi';

// FE-T117: 방송 상세의 후원 영역(FE-D225~FE-D229). 응답 시점은 테스트가 정한다. 가짜 Client는 취소 신호를 무시하고 늦게라도 답하므로,
// 늦은 응답을 버리는 것이 공통 Client의 취소에만 기대지 않는지 본다. 요청은 순서대로 calls에 쌓이고, 요청 수는 이것으로 센다.
const T = DONATION_TEXT.history;
interface Call {
  /** `목록:커서`(첫 페이지는 `목록:처음`) 또는 `합계`. 방송이 5가 아니면 앞에 방송 ID를 붙인다. */
  name: string;
  signal: AbortSignal;
  resolve: (value: PublicDonationPage | DonationSummary) => Promise<void>;
  reject: (error: Error) => Promise<void>;
}
let calls: Call[];
const client = {
  request: ({ path, params, signal }: { path: string; params?: { cursor?: string }; signal: AbortSignal }) =>
    new Promise((resolve, reject) => {
      const [, id, summary] = /^\/v1\/broadcasts\/(\d+)\/donations(\/summary)?$/.exec(path)!;
      calls.push({
        name: `${id === '5' ? '' : `${id}/`}${summary === undefined ? `목록:${params?.cursor ?? '처음'}` : '합계'}`,
        signal,
        resolve: (value) => act(async () => resolve(value)),
        reject: (error) => act(async () => reject(error)),
      });
    }),
} as unknown as ApiClient;
const names = () => calls.map(({ name }) => name);
/** 그 이름의 마지막 요청. */
const last = (name: string) => {
  const call = calls.findLast((c) => c.name === name);
  if (call === undefined) throw new Error(`${name} 요청이 없다: ${names().join(', ')}`);
  return call;
};
const FIRST = '목록:처음';
const SUMMARY = '합계';

const donation = (id: number, over: Partial<PublicDonation> = {}): PublicDonation => ({
  donationId: id,
  donorNickname: `후원자${id}`,
  amount: 1000 * id,
  message: `메시지 ${id}`,
  completedAt: '2026-12-25T08:00:00Z',
  ...over,
});
const pageOf = (ids: number[], nextCursor: string | null = null): PublicDonationPage => ({ items: ids.map((id) => donation(id)), nextCursor, hasNext: nextCursor !== null });
const total = (totalAmount: number, donationCount: number): DonationSummary => ({ totalAmount, donationCount });
const problem = (status: number, code: string) => new ApiError({ kind: 'http', status, problem: { code, fieldErrors: [] } });
const BUSY = problem(503, 'DONATION_SUMMARY_BUSY');
const BROKEN = problem(500, 'COMMON_INTERNAL_ERROR');
const NOT_FOUND = problem(404, 'BROADCAST_NOT_FOUND');

const onBroadcastNotFound = vi.fn();
let queryClient: QueryClient;
let tabs: ReturnType<typeof createFakeBroadcastChannelClass>;

beforeEach(() => {
  queryClient = createQueryClient();
  calls = [];
  onBroadcastNotFound.mockReset();
  tabs = createFakeBroadcastChannelClass();
  vi.stubGlobal('BroadcastChannel', tabs.Channel);
});
afterEach(() => vi.unstubAllGlobals());

const ui = (status: BroadcastStatus = 'LIVE', broadcastId = 5) => (
  <QueryClientProvider client={queryClient}>
    <DonationSection key={broadcastId} client={client} broadcastId={broadcastId} status={status} onBroadcastNotFound={onBroadcastNotFound} />
  </QueryClientProvider>
);
const open = (status: BroadcastStatus = 'LIVE') => ({ ...render(ui(status)), user: userEvent.setup() });
/** 첫 조회가 모두 끝난 화면. */
async function opened(page = pageOf([9, 8], 'c1'), summary = total(150_000, 12)) {
  const view = open();
  await last(FIRST).resolve(page);
  await last(SUMMARY).resolve(summary);
  calls = [];
  return view;
}
const section = () => screen.getByRole('region', { name: T.title });
const donors = () => within(section()).queryAllByRole('listitem').map((el) => el.querySelector('bdi')!.textContent);
const button = (name: string) => screen.getByRole('button', { name });
const noButton = (name: string) => expect(screen.queryByRole('button', { name })).toBeNull();
const signal = (broadcastId = 5) => act(async () => publishDonationCompleted(broadcastId));

describe('표시 (FE-D225)', () => {
  it('닉네임·금액·메시지·완료 시각과 합계를 받은 순서대로 보인다', async () => {
    open();
    expect(names().sort()).toEqual([FIRST, SUMMARY].sort());
    expect(within(section()).getByRole('status')).toHaveTextContent(T.loading);
    expect(within(section()).getByRole('status')).toHaveTextContent(T.summaryLoading);
    await last(FIRST).resolve(pageOf([9, 8]));
    await last(SUMMARY).resolve(total(150_000, 1200));
    expect(donors()).toEqual(['후원자9', '후원자8']);
    const [first] = within(section()).getAllByRole('listitem');
    expect(first).toHaveTextContent('9,000원');
    expect(first).toHaveTextContent('메시지 9');
    expect(first!.querySelector('time')).toHaveAttribute('dateTime', '2026-12-25T08:00:00Z');
    expect(section()).toHaveTextContent('합계 150,000원 · 1,200건');
    expect(within(section()).getByRole('status')).toBeEmptyDOMElement();
    noButton(T.more);
  });

  it('닉네임과 메시지를 HTML로 해석하지 않고 글 방향을 격리한다. 메시지가 없으면 생략한다', async () => {
    open();
    await last(FIRST).resolve({ items: [donation(2, { donorNickname: '<i>닉</i>', message: '<b>굵게</b>' }), donation(1, { message: null })], nextCursor: null, hasNext: false });
    expect(screen.getByText('<i>닉</i>').tagName).toBe('BDI');
    expect(screen.getByText('<b>굵게</b>')).toHaveAttribute('dir', 'auto');
    expect(section().querySelectorAll('[data-part="message"]')).toHaveLength(1);
  });

  it('후원이 없으면 빈 상태를 안내하고 합계 0을 보인다', async () => {
    await opened(pageOf([]), total(0, 0));
    expect(section()).toHaveTextContent(T.empty);
    expect(section()).toHaveTextContent('합계 0원 · 0건');
  });

  it('READY에서는 보이지 않고 요청하지 않는다. LIVE가 되면 처음 조회하고, 그 뒤 상태가 바뀌어도 다시 조회하지 않는다', async () => {
    const view = open('READY');
    expect(screen.queryByRole('region')).toBeNull();
    expect(calls).toEqual([]);
    view.rerender(ui('LIVE'));
    expect(names().sort()).toEqual([FIRST, SUMMARY].sort());
    await last(FIRST).resolve(pageOf([9]));
    await last(SUMMARY).resolve(total(9000, 1));
    for (const status of ['INTERRUPTED', 'LIVE', 'ENDED'] as const) view.rerender(ui(status));
    expect(calls).toHaveLength(2);
    expect(donors()).toEqual(['후원자9']);
  });

  it.each(['INTERRUPTED', 'ENDED'] as const)('%s에서 바로 열어도 보인다', (status) => {
    open(status);
    expect(section()).toBeInTheDocument();
    expect(calls).toHaveLength(2);
  });

  it('창 포커스 복귀와 네트워크 재연결로 다시 조회하지 않는다', async () => {
    await opened();
    await act(async () => {
      window.dispatchEvent(new Event('focus'));
      document.dispatchEvent(new Event('visibilitychange'));
      window.dispatchEvent(new Event('offline'));
      window.dispatchEvent(new Event('online'));
    });
    expect(calls).toEqual([]);
  });
});

describe('더 보기 (FE-D226)', () => {
  it('받은 커서로 아래에 이어 붙이고, 마지막이면 버튼이 없다', async () => {
    const { user } = await opened();
    await user.click(button(T.more));
    expect(names()).toEqual(['목록:c1']);
    expect(donors()).toEqual(['후원자9', '후원자8']);
    await last('목록:c1').resolve(pageOf([7, 6]));
    expect(donors()).toEqual(['후원자9', '후원자8', '후원자7', '후원자6']);
    noButton(T.more);
  });

  it('연속으로 눌러도 요청은 한 번이다', async () => {
    await opened();
    const more = button(T.more);
    act(() => {
      fireEvent.click(more);
      fireEvent.click(more);
    });
    fireEvent.click(more);
    expect(names()).toEqual(['목록:c1']);
    expect(more).toHaveAttribute('aria-disabled', 'true');
  });

  it('실패하면 목록을 두고 같은 커서로 다시 시도한다. 합계는 부르지 않는다', async () => {
    const { user } = await opened();
    await user.click(button(T.more));
    await last('목록:c1').reject(BROKEN);
    expect(donors()).toEqual(['후원자9', '후원자8']);
    expect(screen.getByRole('alert')).toHaveTextContent(T.moreError);
    expect(button(T.moreRetry)).toHaveFocus();
    await user.click(button(T.moreRetry));
    expect(names()).toEqual(['목록:c1', '목록:c1']);
    await last('목록:c1').resolve(pageOf([7]));
    expect(donors()).toEqual(['후원자9', '후원자8', '후원자7']);
    expect(screen.queryByRole('alert')).toBeNull();
  });
});

describe('갱신 (FE-D226)', () => {
  /** 두 페이지를 펼친 화면. 다음 커서는 c2다. */
  async function expanded() {
    const view = await opened();
    await view.user.click(button(T.more));
    await last('목록:c1').resolve(pageOf([7, 6], 'c2'));
    calls = [];
    return view;
  }

  it('펼쳤어도 첫 페이지만 한 번 부르고, 성공하면 목록과 커서를 함께 바꾼다. 더 보기는 새 커서로 이어진다', async () => {
    const { user } = await expanded();
    await user.click(button(T.refresh));
    expect(names().sort()).toEqual([FIRST, SUMMARY].sort());
    // 응답 전에는 펼친 목록을 그대로 둔다
    expect(donors()).toEqual(['후원자9', '후원자8', '후원자7', '후원자6']);
    await last(FIRST).resolve(pageOf([10, 9], 'n1'));
    await last(SUMMARY).resolve(total(160_000, 13));
    expect(donors()).toEqual(['후원자10', '후원자9']);
    expect(section()).toHaveTextContent('합계 160,000원 · 13건');
    // 나머지 페이지를 따라 부르지 않는다
    expect(calls).toHaveLength(2);
    await user.click(button(T.more));
    expect(names().slice(2)).toEqual(['목록:n1']);
    await last('목록:n1').resolve(pageOf([8]));
    expect(donors()).toEqual(['후원자10', '후원자9', '후원자8']);
  });

  it('실패하면 펼친 목록과 커서를 유지하고 최신이 아닐 수 있다고 안내한다. 더 보기는 기존 커서로 이어진다', async () => {
    const { user } = await expanded();
    await user.click(button(T.refresh));
    await last(FIRST).reject(BROKEN);
    await last(SUMMARY).resolve(total(160_000, 13));
    expect(donors()).toEqual(['후원자9', '후원자8', '후원자7', '후원자6']);
    expect(screen.getByRole('alert')).toHaveTextContent(T.stale);
    expect(calls).toHaveLength(2);
    await user.click(button(T.more));
    expect(names().slice(2)).toEqual(['목록:c2']);
    await last('목록:c2').resolve(pageOf([5]));
    expect(donors()).toEqual(['후원자9', '후원자8', '후원자7', '후원자6', '후원자5']);
  });

  it('더 보기로 이어 붙여도 갱신에 실패했다는 안내는 남는다', async () => {
    const { user } = await expanded();
    await user.click(button(T.refresh));
    await last(FIRST).reject(BROKEN);
    await user.click(button(T.more));
    await last('목록:c2').resolve(pageOf([5]));
    expect(screen.getByRole('alert')).toHaveTextContent(T.stale);
    await user.click(button(T.retry));
    await last(FIRST).resolve(pageOf([10], 'n1'));
    expect(screen.queryByRole('alert')).toBeNull();
    expect(donors()).toEqual(['후원자10']);
  });

  it('진행 중인 더 보기를 취소하고 대신한다. 늦게 온 응답은 붙지 않는다', async () => {
    const { user } = await opened();
    await user.click(button(T.more));
    const more = last('목록:c1');
    await user.click(button(T.refresh));
    expect(more.signal.aborted).toBe(true);
    expect(names().filter((name) => name === FIRST)).toHaveLength(1);
    await more.resolve(pageOf([7, 6], 'c2'));
    expect(donors()).toEqual(['후원자9', '후원자8']);
    // 취소한 요청이 끝나도 갱신은 진행 중이다. 더 보기를 다시 보내지 않는다
    expect(button(T.more)).toHaveAttribute('aria-disabled', 'true');
    await user.click(button(T.more));
    expect(names().filter((name) => name === '목록:c1')).toHaveLength(1);
    await last(FIRST).resolve(pageOf([10], 'n1'));
    expect(donors()).toEqual(['후원자10']);
    expect(screen.queryByRole('alert')).toBeNull();
    await user.click(button(T.more));
    expect(names().at(-1)).toBe('목록:n1');
  });

  it('갱신과 더 보기가 모두 실패하면 두 안내를 함께 보인다', async () => {
    const { user } = await expanded();
    await user.click(button(T.refresh));
    await last(FIRST).reject(BROKEN);
    await user.click(button(T.more));
    await last('목록:c2').reject(BROKEN);
    expect(screen.getAllByRole('alert').map((el) => el.textContent)).toEqual([expect.stringContaining(T.stale), expect.stringContaining(T.moreError)]);
  });

  it('갱신하는 동안에는 더 보기와 새로고침을 겹쳐 보내지 않는다', async () => {
    const { user } = await opened();
    await user.click(button(T.refresh));
    await user.click(button(T.more));
    await user.click(button(T.refresh));
    expect(names().sort()).toEqual([FIRST, SUMMARY].sort());
  });

  it('다시 들어오면 이전에 펼친 목록을 보이지 않고 첫 페이지부터 조회한다', async () => {
    const { unmount } = await expanded();
    unmount();
    open();
    expect(donors()).toEqual([]);
    expect(names().sort()).toEqual([FIRST, SUMMARY].sort());
    await last(FIRST).resolve(pageOf([10], 'n1'));
    expect(donors()).toEqual(['후원자10']);
  });

  it('StrictMode에서 두 번 마운트해도 마지막 조회로 화면을 채운다', async () => {
    render(<StrictMode>{ui()}</StrictMode>);
    await last(FIRST).resolve(pageOf([9]));
    await last(SUMMARY).resolve(total(9000, 1));
    expect(donors()).toEqual(['후원자9']);
    expect(section()).toHaveTextContent('합계 9,000원 · 1건');
    expect(tabs.openCount()).toBe(1);
  });
});

describe('완료 신호 (FE-D227)', () => {
  it('같은 방송의 신호에만 목록과 합계를 한 번씩 다시 조회하고, 값은 응답을 따른다', async () => {
    await opened();
    await signal(6);
    expect(calls).toEqual([]);
    await signal();
    expect(names().sort()).toEqual([FIRST, SUMMARY].sort());
    expect(donors()).toEqual(['후원자9', '후원자8']);
    await last(FIRST).resolve(pageOf([10, 9], 'n1'));
    await last(SUMMARY).resolve(total(160_000, 13));
    expect(donors()).toEqual(['후원자10', '후원자9']);
  });

  it('조회 중에 온 여러 신호는 그 조회가 끝난 뒤 한 번으로 합친다. 목록과 합계가 따로 기다린다', async () => {
    open();
    await signal();
    await signal();
    expect(calls).toHaveLength(2);
    await last(FIRST).resolve(pageOf([9]));
    expect(names().filter((name) => name === FIRST)).toHaveLength(2);
    expect(names().filter((name) => name === SUMMARY)).toHaveLength(1);
    await last(SUMMARY).resolve(total(9000, 1));
    await last(FIRST).resolve(pageOf([10, 9]));
    await last(SUMMARY).resolve(total(19_000, 2));
    expect(donors()).toEqual(['후원자10', '후원자9']);
    expect(section()).toHaveTextContent('합계 19,000원 · 2건');
    expect(calls).toHaveLength(4);
  });

  it('더 보기 중에 오면 그 요청을 취소하고 첫 페이지를 바로 다시 조회한다', async () => {
    const { user } = await opened();
    await user.click(button(T.more));
    await signal();
    expect(last('목록:c1').signal.aborted).toBe(true);
    expect(names().filter((name) => name === FIRST)).toHaveLength(1);
    await last(FIRST).resolve(pageOf([10], 'n1'));
    expect(donors()).toEqual(['후원자10']);
    expect(names().filter((name) => name === FIRST)).toHaveLength(1);
  });

  it('조회가 실패해도 그사이 온 신호의 재조회는 한 번 한다', async () => {
    open();
    await signal();
    await last(SUMMARY).reject(BUSY);
    expect(names().filter((name) => name === SUMMARY)).toHaveLength(2);
    await last(SUMMARY).reject(BUSY);
    expect(names().filter((name) => name === SUMMARY)).toHaveLength(2);
  });

  it('채널을 쓸 수 없어도 화면과 수동 새로고침은 동작한다', async () => {
    vi.stubGlobal('BroadcastChannel', undefined);
    const { user } = await opened();
    await user.click(button(T.refresh));
    await last(FIRST).resolve(pageOf([10]));
    expect(donors()).toEqual(['후원자10']);
  });

  it('화면을 떠나면 채널을 닫고 요청을 취소한다. 늦은 응답은 방송 없음도 알리지 않고, 기다리던 신호로 다시 조회하지 않는다', async () => {
    const { unmount } = open();
    await signal();
    unmount();
    expect(tabs.openCount()).toBe(0);
    expect(calls.every((call) => call.signal.aborted)).toBe(true);
    await last(FIRST).reject(NOT_FOUND);
    await last(SUMMARY).resolve(total(1, 1));
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
    expect(calls).toHaveLength(2);
  });

  it('방송이 바뀌면 이전 방송의 늦은 응답과 신호를 무시한다', async () => {
    const view = open();
    const before = last(FIRST);
    view.rerender(ui('LIVE', 6));
    expect(names().slice(2).sort()).toEqual(['6/목록:처음', '6/합계'].sort());
    await before.resolve(pageOf([9]));
    expect(donors()).toEqual([]);
    await last('6/목록:처음').resolve(pageOf([3]));
    await last('6/합계').resolve(total(3000, 1));
    await signal(5);
    expect(donors()).toEqual(['후원자3']);
    expect(calls).toHaveLength(4);
  });
});

describe('실패와 방송 삭제 (FE-D228)', () => {
  it('합계가 503이어도 목록은 유지하고 0원으로 보이지 않는다. 다시 시도는 합계만 부른다', async () => {
    const { user } = open();
    await last(FIRST).resolve(pageOf([9]));
    await last(SUMMARY).reject(BUSY);
    expect(donors()).toEqual(['후원자9']);
    expect(screen.getByRole('alert')).toHaveTextContent(T.summaryError);
    expect(section()).not.toHaveTextContent('0건');
    calls = [];
    await user.click(button(T.summaryRetry));
    expect(names()).toEqual([SUMMARY]);
    expect(within(section()).getByRole('status')).toHaveTextContent(T.summaryLoading);
    await last(SUMMARY).resolve(total(9000, 1));
    expect(section()).toHaveTextContent('합계 9,000원 · 1건');
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('목록이 실패해도 합계는 유지하고 빈 목록으로 보이지 않는다. 다시 시도는 목록만 부른다', async () => {
    const { user } = open();
    await last(SUMMARY).resolve(total(9000, 1));
    await last(FIRST).reject(BROKEN);
    expect(section()).toHaveTextContent('합계 9,000원 · 1건');
    expect(screen.getByRole('alert')).toHaveTextContent(T.loadError);
    expect(section()).not.toHaveTextContent(T.empty);
    noButton(T.more);
    calls = [];
    await user.click(button(T.retry));
    expect(names()).toEqual([FIRST]);
    await last(FIRST).resolve(pageOf([9]));
    expect(donors()).toEqual(['후원자9']);
  });

  it('합계 갱신이 실패하면 이전 합계를 두고 최신이 아닐 수 있다고 안내한다', async () => {
    const { user } = await opened();
    await user.click(button(T.refresh));
    await last(FIRST).resolve(pageOf([10]));
    await last(SUMMARY).reject(BUSY);
    expect(section()).toHaveTextContent('합계 150,000원 · 12건');
    expect(screen.getByRole('alert')).toHaveTextContent(T.summaryStale);
  });

  it.each([FIRST, SUMMARY])('%s 조회가 BROADCAST_NOT_FOUND면 상위 화면에 한 번 알린다', async (name) => {
    open();
    await last(name).reject(NOT_FOUND);
    expect(onBroadcastNotFound).toHaveBeenCalledTimes(1);
  });

  it('더 보기가 BROADCAST_NOT_FOUND여도 알린다', async () => {
    const { user } = await opened();
    await user.click(button(T.more));
    await last('목록:c1').reject(NOT_FOUND);
    expect(onBroadcastNotFound).toHaveBeenCalledTimes(1);
  });

  it('다른 404와 오류는 방송 삭제로 보지 않는다', async () => {
    open();
    await last(FIRST).reject(problem(404, 'COMMON_NOT_FOUND'));
    await last(SUMMARY).reject(BROKEN);
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
    expect(screen.getAllByRole('alert')).toHaveLength(2);
  });
});

describe('포커스', () => {
  it('누른 다시 시도 버튼이 사라지면 후원 영역으로 옮긴다', async () => {
    const { user } = open();
    await last(FIRST).reject(BROKEN);
    await user.click(button(T.retry));
    await last(FIRST).resolve(pageOf([9]));
    expect(section()).toHaveFocus();
  });

  it('사용자가 떠난 포커스는 버튼이 사라져도 되찾지 않는다', async () => {
    const { user } = await opened();
    await user.click(button(T.more));
    await user.click(document.body);
    await last('목록:c1').resolve(pageOf([7]));
    expect(document.body).toHaveFocus();
  });

  it('마지막 페이지를 받아 더 보기 버튼이 사라지면 후원 영역으로 옮긴다', async () => {
    const { user } = await opened();
    await user.click(button(T.more));
    expect(button(T.more)).toHaveFocus();
    await last('목록:c1').resolve(pageOf([7]));
    expect(section()).toHaveFocus();
  });
});
