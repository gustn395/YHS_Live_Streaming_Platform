import { act, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { createQueryClient } from '../../shared/query/queryClient';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import type { Comment, CommentPage } from './commentApi';
import { CommentSection } from './CommentSection';
import { COMMENT_TEXT as T } from './commentText';

// FE-T111: 공개 댓글 영역(FE-D177~FE-D179). 응답 시점은 테스트가 정한다. 가짜 Client는 취소 신호를 무시하고 늦게라도 답하므로,
// 늦은 응답을 버리는 것이 공통 Client의 취소에만 기대지 않는지 본다. 실제 배치(줄바꿈·넘침)는 E2E-21이 본다.
interface Call {
  path: string;
  page: number;
  signal: AbortSignal;
  resolve: (value: CommentPage) => Promise<void>;
  reject: (error: Error) => Promise<void>;
}
let calls: Call[];
const client = {
  request: ({ path, params, signal }: { path: string; params: { page: number }; signal: AbortSignal }) =>
    new Promise((resolve, reject) => {
      calls.push({ path, page: params.page, signal, resolve: (value) => act(async () => resolve(value)), reject: (error) => act(async () => reject(error)) });
    }),
} as unknown as ApiClient;
const onBroadcastNotFound = vi.fn();

const comment = (id: number, over: Partial<Comment> = {}): Comment => ({
  id,
  broadcastId: 5,
  authorId: 3,
  authorNickname: `작성자${id}`,
  content: `댓글 본문 ${id}`,
  createdAt: '2026-12-17T01:00:00Z',
  updatedAt: '2026-12-17T01:00:00Z',
  ...over,
});
/** 화면 기준 page(1부터)의 응답. */
const pageOf = (page: number, items: Comment[], totalElements = 45): CommentPage => ({
  items,
  page: page - 1,
  size: 20,
  totalElements,
  totalPages: Math.ceil(totalElements / 20),
});
const problem = (status: number, code: string | null) => new ApiError({ kind: 'http', status, problem: code === null ? null : { code, fieldErrors: [] } });
const notFound = () => problem(404, 'BROADCAST_NOT_FOUND');

// 조회는 로그인과 관계없다. 비로그인으로 띄운다(쓰기는 CommentSection.write.test.tsx)
const guest = { state: { status: 'unauthenticated', epoch: 0, reason: 'initial' } } as unknown as AuthContextValue;
const ui = (notify: () => void = onBroadcastNotFound) => (
  <MemoryRouter>
    <QueryClientProvider client={queryClient}>
      <AuthContext value={guest}>
        <CommentSection client={client} broadcastId={5} loginHref="/login" onBroadcastNotFound={notify} />
      </AuthContext>
    </QueryClientProvider>
  </MemoryRouter>
);
const open = () => {
  const view = render(ui());
  return { ...view, user: userEvent.setup() };
};
const section = () => screen.getByRole('region', { name: T.title });
const contents = () => [...section().querySelectorAll('[data-part="content"]')].map((el) => el.textContent);
const button = (name: string) => screen.getByRole('button', { name });
const status = () => within(section()).getByRole('status').textContent;

/** 테스트마다 새 캐시. 다시 그려도 같은 것을 쓴다. */
let queryClient: QueryClient;

beforeEach(() => {
  queryClient = createQueryClient();
  calls = [];
  onBroadcastNotFound.mockReset();
});

describe('표시 (FE-D179)', () => {
  it('받은 순서대로 닉네임·본문·작성 시각과 전체 댓글 수를 보인다', async () => {
    open();
    expect(calls.map(({ path, page }) => [path, page])).toEqual([['/v1/broadcasts/5/comments', 0]]);
    expect(status()).toBe(T.loading);
    await calls[0]!.resolve(pageOf(1, [comment(9), comment(8)]));
    expect(contents()).toEqual(['댓글 본문 9', '댓글 본문 8']);
    expect(screen.getByText('작성자9')).toBeInTheDocument();
    expect(section().querySelector('time')).toHaveAttribute('dateTime', '2026-12-17T01:00:00Z');
    expect(within(section()).getByText('45')).toBeInTheDocument();
    expect(status()).toBe('');
  });

  it('수정된 댓글에만 수정 시각을 더한다', async () => {
    open();
    await calls[0]!.resolve(pageOf(1, [comment(9, { updatedAt: '2026-12-17T02:30:00Z' }), comment(8)]));
    const [edited, plain] = within(section()).getAllByRole('listitem');
    expect([...edited!.querySelectorAll('time')].map((el) => el.dateTime)).toEqual(['2026-12-17T01:00:00Z', '2026-12-17T02:30:00Z']);
    expect(edited).toHaveTextContent(T.edited);
    expect(plain!.querySelectorAll('time')).toHaveLength(1);
    expect(plain).not.toHaveTextContent(T.edited);
  });

  it('본문을 HTML로 해석하지 않고 줄바꿈을 지키며, 본문과 닉네임의 글 방향을 격리한다', async () => {
    const content = '<img src=x onerror="alert(1)">\n둘째 줄\u202E역방향';
    open();
    await calls[0]!.resolve(pageOf(1, [comment(9, { content, authorNickname: '<b>닉</b>\u202E' })]));
    expect(contents()).toEqual([content]);
    expect(section().querySelector('img, b')).toBeNull();
    expect(section().querySelector('[data-part="content"]')).toHaveAttribute('dir', 'auto');
    expect(section().querySelector('bdi')).toHaveTextContent('<b>닉</b>');
  });

  it('댓글이 없으면 없다고 안내하고 페이지 이동을 두지 않는다', async () => {
    open();
    await calls[0]!.resolve(pageOf(1, [], 0));
    expect(status()).toBe(T.empty);
    expect(within(section()).getByText('0')).toBeInTheDocument();
    expect(screen.queryByRole('navigation')).toBeNull();
  });
});

describe('페이지 이동·갱신 (FE-D177, FE-D178)', () => {
  it('다음·이전으로 이동하고, 조회 중에는 앞 응답의 목록·페이지·전체 수를 함께 유지한다', async () => {
    const { user } = open();
    await calls[0]!.resolve(pageOf(1, [comment(9)]));
    expect(button(T.prev)).toHaveAttribute('aria-disabled', 'true');
    await user.click(button(T.prev));
    expect(calls).toHaveLength(1);

    await user.click(button(T.next));
    expect(calls[1]!.page).toBe(1);
    expect(status()).toBe(T.loading);
    expect(contents()).toEqual(['댓글 본문 9']);
    expect(screen.getByText(T.pageStatus(1, 3))).toBeInTheDocument();
    expect(within(section()).getByText('45')).toBeInTheDocument();
    expect(within(section()).getByRole('list')).toHaveAttribute('aria-busy', 'true');

    await calls[1]!.resolve(pageOf(2, [comment(7)], 61));
    expect(contents()).toEqual(['댓글 본문 7']);
    expect(screen.getByText(T.pageStatus(2, 4))).toBeInTheDocument();
    expect(within(section()).getByText('61')).toBeInTheDocument();
    expect(button(T.next)).toHaveFocus();
    await user.click(button(T.prev));
    expect(calls[2]!.page).toBe(0);
  });

  it('마지막 페이지에서는 다음으로 가지 않는다', async () => {
    const { user } = open();
    await calls[0]!.resolve(pageOf(1, [comment(9)], 1));
    expect(button(T.next)).toHaveAttribute('aria-disabled', 'true');
    await user.click(button(T.next));
    expect(calls).toHaveLength(1);
  });

  it('전체 수가 잠시 목록보다 적어도(CM-D014 (4)) 전체 페이지 수를 현재 페이지보다 작게 보이지 않는다', async () => {
    open();
    await calls[0]!.resolve(pageOf(1, [comment(9)], 0));
    expect(screen.getByText(T.pageStatus(1, 1))).toBeInTheDocument();
    expect(button(T.next)).toHaveAttribute('aria-disabled', 'true');
  });

  it('새로고침은 보던 페이지를 다시 조회한다', async () => {
    const { user } = open();
    await calls[0]!.resolve(pageOf(1, [comment(9)]));
    await user.click(button(T.next));
    await calls[1]!.resolve(pageOf(2, [comment(7)]));
    await user.click(button(T.refresh));
    expect(calls.map((c) => c.page)).toEqual([0, 1, 1]);
  });

  it('페이지가 범위를 벗어나 비었으면 안내하고 첫 페이지로 돌아가게 한다', async () => {
    const { user } = open();
    await calls[0]!.resolve(pageOf(1, [comment(9)]));
    await user.click(button(T.next));
    await calls[1]!.resolve(pageOf(2, [], 20));
    expect(status()).toBe(T.pageOutOfRange);
    expect(section()).toContainElement(document.activeElement as HTMLElement);
    await user.click(button(T.firstPage));
    await calls[2]!.resolve(pageOf(1, [comment(9)], 20));
    expect(calls[2]!.page).toBe(0);
    expect(contents()).toEqual(['댓글 본문 9']);
    expect(section()).toContainElement(document.activeElement as HTMLElement);
  });

  it('상위 화면이 다시 그려져 알림 함수가 바뀌어도 다시 조회하지 않는다', async () => {
    const { rerender } = open();
    await calls[0]!.resolve(pageOf(1, [comment(9)]));
    rerender(ui(() => undefined));
    expect(calls).toHaveLength(1);
  });
});

describe('오류와 방송 없음 (FE-D178)', () => {
  it.each([
    ['5xx', problem(500, 'COMMON_INTERNAL_ERROR')],
    ['네트워크 오류', new ApiError({ kind: 'network' })],
    ['code가 다른 404', problem(404, 'COMMENT_NOT_FOUND')],
    ['code가 없는 404', problem(404, null)],
  ])('%s는 댓글 영역의 오류로만 보이고, 다시 시도해야 다시 조회한다', async (_, error) => {
    const { user } = open();
    await calls[0]!.resolve(pageOf(1, [comment(9)]));
    await user.click(button(T.next));
    await calls[1]!.reject(error);
    expect(within(section()).getByRole('alert')).toHaveTextContent(T.loadError);
    // 실패한 페이지와 다른 응답의 목록·페이지·전체 수를 남기지 않는다
    expect(contents()).toEqual([]);
    expect(screen.queryByRole('navigation')).toBeNull();
    expect(within(section()).queryByText('45')).toBeNull();
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
    expect(button(T.retry)).toHaveFocus();
    expect(calls).toHaveLength(2);

    await user.click(button(T.retry));
    expect(calls[2]!.page).toBe(1);
    // 누른 버튼이 사라져도 조회 중에 포커스를 잃지 않는다
    expect(section()).toContainElement(document.activeElement as HTMLElement);
    await calls[2]!.resolve(pageOf(2, [comment(7)]));
    expect(contents()).toEqual(['댓글 본문 7']);
    expect(within(section()).queryByRole('alert')).toBeNull();
  });

  it('BROADCAST_NOT_FOUND면 상위 화면에 한 번 알린다', async () => {
    open();
    await calls[0]!.reject(notFound());
    expect(onBroadcastNotFound).toHaveBeenCalledTimes(1);
  });
});

describe('늦은 응답 (FE-D177 (3), FE-D178 (2))', () => {
  it.each([
    ['정상 응답', (call: Call) => call.resolve(pageOf(2, [comment(7)], 99))],
    ['일반 오류', (call: Call) => call.reject(problem(500, 'COMMON_INTERNAL_ERROR'))],
    ['BROADCAST_NOT_FOUND', (call: Call) => call.reject(notFound())],
  ])('이전 페이지 요청의 늦은 %s는 로딩 중에도 결과가 온 뒤에도 아무것도 바꾸지 않는다', async (_, settle) => {
    const { user } = open();
    await calls[0]!.resolve(pageOf(1, [comment(9)]));
    // 2페이지 요청이 끝나기 전에 3페이지로, 다시 새로고침으로 넘어간다
    await user.click(button(T.next));
    await user.click(button(T.next));
    await user.click(button(T.refresh));
    // 끝난 첫 요청은 취소할 것이 없다(RF-D023: 취소는 진행 중인 요청만). 진행 중이던 2·3페이지 요청은 취소한다
    expect(calls.map((c) => [c.page, c.signal.aborted])).toEqual([[0, false], [1, true], [2, true], [2, false]]);

    await settle(calls[1]!);
    expect(status()).toBe(T.loading);
    expect(contents()).toEqual(['댓글 본문 9']);
    expect(screen.getByText(T.pageStatus(1, 3))).toBeInTheDocument();
    expect(within(section()).getByText('45')).toBeInTheDocument();

    await calls[3]!.resolve(pageOf(3, [comment(5)]));
    await settle(calls[2]!);
    expect(status()).toBe('');
    expect(contents()).toEqual(['댓글 본문 5']);
    expect(screen.getByText(T.pageStatus(3, 3))).toBeInTheDocument();
    expect(within(section()).queryByRole('alert')).toBeNull();
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
  });

  it('화면을 떠나면 요청을 취소하고, 늦은 BROADCAST_NOT_FOUND를 알리지 않는다', async () => {
    const { unmount } = open();
    unmount();
    expect(calls[0]!.signal.aborted).toBe(true);
    await calls[0]!.reject(notFound());
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
  });
});
