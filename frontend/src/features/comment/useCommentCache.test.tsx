import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { act, render } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient, ResponseParser } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import type { ApiRequest } from '../../shared/api/requestOptions';
import { createQueryClient } from '../../shared/query/queryClient';
import type { Comment, CommentPage } from './commentApi';
import { commentKeys } from './commentQueries';
import { useCommentList } from './useCommentList';
import { useCommentWrites, type CommentAuthor } from './useCommentWrites';

// FE-T125: 댓글 목록·쓰기의 Query 캐시(RF-D023 (3), DQ1·DQ3, DQ5 보완 (4))

interface Call {
  method: string;
  path: string;
  page: number | null;
  aborted: boolean;
  resolve: (body: unknown, status?: number) => void;
  reject: (error: unknown) => void;
}

let calls: Call[];

const comment = (broadcastId: number, id: number, content = `댓글 ${id}`): Record<string, unknown> => ({
  id,
  broadcastId,
  authorId: 7,
  authorNickname: '시청자',
  content,
  createdAt: '2026-12-21T10:00:00Z',
  updatedAt: '2026-12-21T10:00:00Z',
});
const pageBody = (broadcastId: number, page: number, ids: number[], totalPages = 3) => ({
  items: ids.map((id) => comment(broadcastId, id)),
  page: page - 1,
  size: 20,
  totalElements: totalPages * 20,
  totalPages,
});

/** 요청마다 응답 시점을 테스트가 정한다. abort되면 공통 Client처럼 canceled로 끝낸다. */
const client = {
  request: (request: ApiRequest, parse?: ResponseParser<unknown>) =>
    new Promise((resolve, reject) => {
      const page = typeof request.params?.page === 'number' ? request.params.page + 1 : null;
      const call: Call = {
        method: request.method,
        path: request.path,
        page,
        aborted: false,
        resolve: (body, status = 200) => {
          try {
            resolve(parse ? parse(body, status) : body);
          } catch (error) {
            reject(error);
          }
        },
        reject,
      };
      request.signal?.addEventListener('abort', () => {
        call.aborted = true;
        reject(new ApiError({ kind: 'canceled' }));
      });
      calls.push(call);
    }),
} as unknown as ApiClient;

const lists = () => calls.filter((c) => c.method === 'get');
const lastList = () => lists().at(-1)!;

type Probe = { list: ReturnType<typeof useCommentList>; writes: ReturnType<typeof useCommentWrites> };
const probes = new Map<'section', Probe>();

function Section({ broadcastId, author }: { broadcastId: number; author: CommentAuthor | null }) {
  const list = useCommentList(client, broadcastId, () => undefined);
  const writes = useCommentWrites(client, broadcastId, author, list, { onBroadcastNotFound: () => undefined, onMemberMismatch: () => false });
  probes.set('section', { list, writes });
  return null;
}

const AUTHOR: CommentAuthor = { epoch: 1, memberId: 7 };

function mount(queryClient: QueryClient, broadcastId = 1, author: CommentAuthor | null = AUTHOR) {
  const view = render(
    <QueryClientProvider client={queryClient}>
      <Section broadcastId={broadcastId} author={author} />
    </QueryClientProvider>,
  );
  return {
    unmount: view.unmount,
    rerender: (next: CommentAuthor | null) =>
      view.rerender(
        <QueryClientProvider client={queryClient}>
          <Section broadcastId={broadcastId} author={next} />
        </QueryClientProvider>,
      ),
  };
}

/** 마지막으로 그린 Hook 결과. */
const latest = () => probes.get('section')!;
const settle = () => act(() => vi.advanceTimersByTimeAsync(0));
const ids = () => latest().list.shown?.items.map((c) => c.id) ?? null;
const cached = (queryClient: QueryClient, broadcastId: number, page: number) =>
  queryClient.getQueryData<CommentPage>(commentKeys.list(broadcastId, page));

beforeEach(() => {
  calls = [];
  vi.useFakeTimers({ shouldAdvanceTime: true });
});

afterEach(() => {
  vi.useRealTimers();
});

describe('다시 들어올 때 캐시 (FE-T125, DQ1)', () => {
  it('같은 방송으로 다시 들어오면 받아 둔 목록을 조회 중으로 바로 보이고 1회 다시 조회한다', async () => {
    const queryClient = createQueryClient();
    const first = mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [1])));
    await settle();
    first.unmount();

    mount(queryClient);
    expect(ids()).toEqual([1]);
    expect(latest().list.loading).toBe(true);
    await settle();
    expect(lists()).toHaveLength(2);
    act(() => lastList().resolve(pageBody(1, 1, [2])));
    await settle();

    expect(ids()).toEqual([2]);
    expect(latest().list.loading).toBe(false);
    expect(lists()).toHaveLength(2);
  });

  it('다시 들어온 첫 조회가 실패하면 받아 둔 목록을 정상 응답으로 보이지 않는다', async () => {
    const queryClient = createQueryClient();
    queryClient.setQueryData(commentKeys.list(1, 1), { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });

    mount(queryClient);
    await settle();
    act(() => lastList().reject(new ApiError({ kind: 'network' })));
    await settle();

    expect(latest().list.failed).toBe(true);
    expect(latest().list.shown).toBeNull();
  });

  it('다른 방송으로 들어오면 이전 방송의 댓글을 보이지 않는다', async () => {
    const queryClient = createQueryClient();
    const first = mount(queryClient, 1);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [1])));
    await settle();
    first.unmount();

    mount(queryClient, 2);
    expect(latest().list.shown).toBeNull();
    expect(latest().list.loading).toBe(true);
  });
});

describe('쓰기 뒤 캐시 정합성 (FE-T125, DQ3)', () => {
  /** 1페이지를 받고 2페이지로 옮겨 받은 상태. 1페이지는 비활성 캐시로 남는다. */
  async function onPage2(queryClient: QueryClient) {
    const view = mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [30, 29])));
    await settle();
    act(() => latest().list.goTo(2));
    await settle();
    act(() => lastList().resolve(pageBody(1, 2, [10, 9])));
    await settle();
    return view;
  }

  it('작성 성공은 그 방송의 비활성 페이지 캐시를 지우고 다른 방송의 캐시는 남긴다', async () => {
    const queryClient = createQueryClient();
    queryClient.setQueryData(commentKeys.list(2, 1), pageBody(2, 1, [5]));
    await onPage2(queryClient);

    act(() => latest().writes.create('새 댓글'));
    await settle();
    act(() => calls.find((c) => c.method === 'post')!.resolve(comment(1, 31, '새 댓글'), 201));
    await settle();

    expect(lastList().page).toBe(1);
    expect(cached(queryClient, 2, 1)).toBeDefined();
    // 1페이지의 작성 전 목록을 다시 보이지 않는다(조회 중에는 마지막으로 보인 2페이지를 둔다)
    expect(ids()).toEqual([10, 9]);
  });

  it('삭제 성공은 그 방송의 비활성 페이지 캐시를 지운다', async () => {
    const queryClient = createQueryClient();
    await onPage2(queryClient);

    act(() => latest().writes.remove(10));
    await settle();
    act(() => calls.find((c) => c.method === 'delete')!.resolve(null, 204));
    await settle();

    expect(cached(queryClient, 1, 1)).toBeUndefined();
    expect(lastList().page).toBe(2);
  });

  it('수정 성공은 같은 댓글이 든 캐시(비활성 포함)만 바꾸고, 진행 중 조회가 없으면 다시 조회하지 않는다', async () => {
    const queryClient = createQueryClient();
    queryClient.setQueryData(commentKeys.list(2, 1), pageBody(2, 1, [10]));
    await onPage2(queryClient);
    queryClient.setQueryData(commentKeys.list(1, 3), pageBody(1, 3, [10, 1])); // 같은 댓글이 든 다른 페이지
    const before = lists().length;
    const page1 = cached(queryClient, 1, 1);

    act(() => latest().writes.startEdit(latest().list.shown!.items[0]!));
    act(() => latest().writes.save('고친 내용'));
    await settle();
    act(() => calls.find((c) => c.method === 'patch')!.resolve(comment(1, 10, '고친 내용')));
    await settle();

    expect(latest().list.shown?.items[0]?.content).toBe('고친 내용');
    expect(cached(queryClient, 1, 3)?.items[0]?.content).toBe('고친 내용');
    expect(cached(queryClient, 1, 1)).toBe(page1);
    expect(cached(queryClient, 2, 1)?.items[0]?.content).toBe('댓글 10');
    expect(lists()).toHaveLength(before);
  });

  it('수정 성공 때 진행 중 조회가 있으면 취소해도 저장 결과가 남고, 1회 다시 조회한다', async () => {
    const queryClient = createQueryClient();
    await onPage2(queryClient);
    act(() => latest().writes.startEdit(latest().list.shown!.items[0]!));
    act(() => latest().writes.save('고친 내용'));
    await settle();
    act(() => latest().list.reload());
    await settle();
    const stale = lastList();

    act(() => calls.find((c) => c.method === 'patch')!.resolve(comment(1, 10, '고친 내용')));
    await settle();

    expect(stale.aborted).toBe(true);
    expect(cached(queryClient, 1, 2)?.items[0]?.content).toBe('고친 내용');
    expect(latest().list.shown?.items[0]?.content).toBe('고친 내용');
    expect(lastList()).not.toBe(stale);
    expect(lastList().page).toBe(2);
  });
});

describe('빈 페이지에서 앞 페이지로 (FE-T125, FE-D183)', () => {
  it('삭제 뒤 지금 페이지가 비어 앞 페이지로 옮기는 동안 빈 목록을 보이지 않는다', async () => {
    const queryClient = createQueryClient();
    mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [30, 29], 2)));
    await settle();
    act(() => latest().list.goTo(2));
    await settle();
    act(() => lastList().resolve(pageBody(1, 2, [10], 2)));
    await settle();

    act(() => latest().writes.remove(10));
    await settle();
    act(() => calls.find((c) => c.method === 'delete')!.resolve(null, 204));
    await settle();
    act(() => lastList().resolve({ items: [], page: 1, size: 20, totalElements: 20, totalPages: 1 }));
    await settle();

    expect(lastList().page).toBe(1);
    expect(latest().list.loading).toBe(true);
    expect(ids()).toEqual([10]);
    act(() => lastList().resolve(pageBody(1, 1, [30, 29], 1)));
    await settle();
    expect(ids()).toEqual([30, 29]);
  });
});

describe('삭제를 기다리는 동안 페이지 이동 (FE-T125, CodeRabbit 지적)', () => {
  it('삭제 응답 전에 다른 페이지로 옮겼으면 그 페이지를 다시 조회하는 동안 삭제를 시작한 페이지가 아니라 마지막으로 보던 페이지를 둔다', async () => {
    const queryClient = createQueryClient();
    mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [30, 29])));
    await settle();
    act(() => latest().list.goTo(2));
    await settle();
    act(() => lastList().resolve(pageBody(1, 2, [20, 19])));
    await settle();

    act(() => latest().writes.remove(20));
    await settle();
    act(() => latest().writes.goTo(3));
    await settle();
    act(() => lastList().resolve(pageBody(1, 3, [10, 9])));
    await settle();
    expect(ids()).toEqual([10, 9]);

    act(() => calls.find((c) => c.method === 'delete')!.resolve(null, 204));
    await settle();

    expect(lastList().page).toBe(3);
    expect(latest().list.loading).toBe(true);
    expect(ids()).toEqual([10, 9]);
  });
});

describe('앞 페이지로 옮기는 중의 수정 (FE-T125, S6 지적)', () => {
  it('수정 응답 전에 조회 페이지가 바뀌어도 그때 진행 중인 조회를 취소하고 다시 조회해, 저장 전 응답이 저장 결과를 덮지 않는다', async () => {
    const queryClient = createQueryClient();
    mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [30, 29], 2)));
    await settle();
    act(() => latest().list.goTo(2));
    await settle();
    act(() => lastList().resolve(pageBody(1, 2, [10, 9], 2)));
    await settle();

    act(() => latest().writes.remove(10));
    await settle();
    act(() => calls.find((c) => c.method === 'delete')!.resolve(null, 204));
    await settle();
    const page2 = lastList(); // 삭제 뒤 2페이지 재조회(진행 중)
    // 그사이 보이는 댓글 9를 고쳐 저장한다(저장 시점의 요청은 2페이지). 2페이지는 다른 사람의 삭제로 비게 된다
    act(() => latest().writes.startEdit(latest().list.shown!.items[1]!));
    act(() => latest().writes.save('고친 내용'));
    await settle();
    act(() => page2.resolve({ items: [], page: 1, size: 20, totalElements: 20, totalPages: 1 }));
    await settle();
    const page1 = lastList(); // 빈 페이지라 1페이지로 옮긴 조회(저장 전 내용을 읽을 수 있음)
    expect(page1.page).toBe(1);

    act(() => calls.find((c) => c.method === 'patch')!.resolve(comment(1, 9, '고친 내용')));
    await settle();

    expect(page1.aborted).toBe(true);
    const refetch = lastList();
    expect(refetch).not.toBe(page1);
    expect(refetch.page).toBe(1);
  });
});

describe('화면을 떠난 뒤의 쓰기 응답 (FE-T125, DQ5 보완 (4), RF-D027)', () => {
  it('작성 주체가 그대로면 화면을 떠난 뒤 도착한 수정 성공은 본문을 캐시에 쓰지 않고 그 방송의 비활성 페이지 캐시를 지운다. 보는 화면이 없으면 조회하지 않는다', async () => {
    const queryClient = createQueryClient();
    queryClient.setQueryData(commentKeys.list(2, 1), pageBody(2, 1, [5]));
    const view = mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [10])));
    await settle();
    act(() => latest().writes.startEdit(latest().list.shown!.items[0]!));
    act(() => latest().writes.save('고친 내용'));
    await settle();

    view.unmount();
    const before = lists().length;
    act(() => calls.find((c) => c.method === 'patch')!.resolve(comment(1, 10, '고친 내용')));
    await settle();

    expect(cached(queryClient, 1, 1)).toBeUndefined();
    expect(cached(queryClient, 2, 1)).toBeDefined();
    expect(lists()).toHaveLength(before);
  });

  it('작성 주체가 바뀐 뒤 도착한 쓰기 성공은 캐시를 바꾸지 않는다', async () => {
    const queryClient = createQueryClient();
    const view = mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [10])));
    await settle();
    act(() => latest().writes.startEdit(latest().list.shown!.items[0]!));
    act(() => latest().writes.save('고친 내용'));
    await settle();
    const page1 = cached(queryClient, 1, 1);

    view.rerender({ epoch: 2, memberId: 8 });
    act(() => calls.find((c) => c.method === 'patch')!.resolve(comment(1, 10, '고친 내용')));
    await settle();

    expect(cached(queryClient, 1, 1)).toBe(page1);
  });
});

/** 첫 화면에서 받은 1페이지를 두고 쓰기를 시작한 뒤 떠나고, 같은 방송으로 다시 들어온 화면의 첫 조회를 돌려준다. */
async function leaveWhileWriting(queryClient: QueryClient, ids: number[], start: () => Promise<void>) {
  const first = mount(queryClient);
  await settle();
  act(() => lastList().resolve(pageBody(1, 1, ids, 1)));
  await settle();
  await start();
  first.unmount();
  mount(queryClient);
  await settle();
  return lastList();
}
const patches = () => calls.filter((c) => c.method === 'patch');
const onePage = (items: Record<string, unknown>[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 });
/** 보이는 첫 댓글을 고쳐 저장한다. 수정창을 연 렌더 뒤에 저장해야 해서 act를 나눈다. */
const editFirst = (text: string) => async () => {
  act(() => latest().writes.startEdit(latest().list.shown!.items[0]!));
  act(() => latest().writes.save(text));
  await settle();
};
const removeOne = (id: number) => async () => {
  act(() => latest().writes.remove(id));
  await settle();
};

describe('떠난 화면의 쓰기와 다시 들어온 화면의 조회 (FE-T125, RF-D027)', () => {
  it('수정이 다시 들어온 화면의 진행 중 조회보다 먼저 끝나면 그 조회를 취소하고 1회 다시 조회한다. 실패로 보이지 않는다', async () => {
    const queryClient = createQueryClient();
    const reentry = await leaveWhileWriting(queryClient, [10], editFirst('고친 내용'));

    act(() => patches()[0]!.resolve(comment(1, 10, '고친 내용')));
    await settle();

    expect(reentry.aborted).toBe(true);
    const refetch = lastList();
    expect(refetch).not.toBe(reentry);
    expect(latest().list.loading).toBe(true);
    expect(latest().list.failed).toBe(false);
    act(() => refetch.resolve(onePage([comment(1, 10, '고친 내용')])));
    await settle();
    expect(latest().list.shown?.items[0]?.content).toBe('고친 내용');
    expect(lists()).toHaveLength(3);
  });

  it('삭제가 다시 들어온 화면의 조회가 끝난 뒤에 끝나면 보던 페이지를 1회 다시 조회하고, 그동안 받아 둔 목록을 조회 중으로 둔다', async () => {
    const queryClient = createQueryClient();
    const reentry = await leaveWhileWriting(queryClient, [10, 9], removeOne(10));
    act(() => reentry.resolve(pageBody(1, 1, [10, 9], 1))); // 커밋 전에 읽은 목록
    await settle();
    expect(latest().list.loading).toBe(false);

    act(() => calls.find((c) => c.method === 'delete')!.resolve(null, 204));
    await settle();

    expect(lists()).toHaveLength(3);
    expect(lastList().page).toBe(1);
    expect(latest().list.loading).toBe(true);
    expect(ids()).toEqual([10, 9]);
    act(() => lastList().resolve(pageBody(1, 1, [9], 1)));
    await settle();
    expect(ids()).toEqual([9]);
    expect(lists()).toHaveLength(3);
  });

  it('커밋 e1 → e2인데 응답이 e2 → e1 순서로 오면, 늦은 e1의 본문을 보이지 않고 다시 조회한다', async () => {
    const queryClient = createQueryClient();
    const reentry = await leaveWhileWriting(queryClient, [10], editFirst('첫째'));
    act(() => reentry.resolve(onePage([comment(1, 10, '첫째')])));
    await settle();
    await editFirst('둘째')();

    act(() => patches()[1]!.resolve(comment(1, 10, '둘째')));
    await settle();
    expect(latest().list.shown?.items[0]?.content).toBe('둘째');
    expect(lists()).toHaveLength(2); // 같은 화면의 수정: 진행 중 조회도 다른 쓰기도 없어 다시 조회하지 않는다

    act(() => patches()[0]!.resolve(comment(1, 10, '첫째')));
    await settle();
    expect(latest().list.shown?.items[0]?.content).toBe('둘째');
    expect(lists()).toHaveLength(3);
    act(() => lastList().resolve(onePage([comment(1, 10, '둘째')])));
    await settle();
    expect(latest().list.shown?.items[0]?.content).toBe('둘째');
  });

  it('커밋 e2 → e1이고 e1 뒤 재조회가 끝난 다음 e2 응답이 오면, e2 응답을 최종으로 보지 않고 다시 조회한다', async () => {
    const queryClient = createQueryClient();
    const reentry = await leaveWhileWriting(queryClient, [10], editFirst('첫째'));
    act(() => reentry.resolve(onePage([comment(1, 10, '원래')])));
    await settle();
    await editFirst('둘째')();

    act(() => patches()[0]!.resolve(comment(1, 10, '첫째')));
    await settle();
    act(() => lastList().resolve(onePage([comment(1, 10, '첫째')]))); // 서버 최종값은 나중에 커밋된 e1
    await settle();
    expect(lists()).toHaveLength(3);
    queryClient.setQueryData(commentKeys.list(1, 2), pageBody(1, 2, [5])); // 이 수정과 무관한 비활성 페이지

    act(() => patches()[1]!.resolve(comment(1, 10, '둘째')));
    await settle();
    expect(cached(queryClient, 1, 2)).toBeDefined(); // 같은 화면의 수정은 비활성 페이지를 지우지 않는다
    expect(lists()).toHaveLength(4);
    expect(latest().list.loading).toBe(true);
    act(() => lastList().resolve(onePage([comment(1, 10, '첫째')])));
    await settle();
    expect(latest().list.shown?.items[0]?.content).toBe('첫째');
  });

  it('떠난 화면 두 곳의 쓰기가 한꺼번에 끝나도 다시 조회는 1회이고, 그 뒤 더 조회하지 않는다', async () => {
    const queryClient = createQueryClient();
    const a = mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [10, 9], 1)));
    await settle();
    await editFirst('A')();
    a.unmount();
    const b = mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [10, 9], 1)));
    await settle();
    await removeOne(9)();
    b.unmount();
    mount(queryClient);
    await settle();
    act(() => lastList().resolve(pageBody(1, 1, [10, 9], 1)));
    await settle();
    const before = lists().length;

    act(() => {
      patches()[0]!.resolve(comment(1, 10, 'A'));
      calls.find((c) => c.method === 'delete')!.resolve(null, 204);
    });
    await settle();
    expect(lists()).toHaveLength(before + 1);
    act(() => lastList().resolve(onePage([comment(1, 10, 'A')])));
    await act(() => vi.advanceTimersByTimeAsync(10_000));
    expect(lists()).toHaveLength(before + 1);
    expect(ids()).toEqual([10]);
  });

  it('재조회가 실패한 뒤 저장 중이던 같은 화면의 수정이 성공하면 최종 목록을 1회 다시 조회하고, 그 조회도 실패하면 더 보내지 않는다', async () => {
    const queryClient = createQueryClient();
    const reentry = await leaveWhileWriting(queryClient, [10, 9], removeOne(9));
    act(() => reentry.resolve(pageBody(1, 1, [10, 9], 1)));
    await settle();
    await editFirst('고친 내용')(); // 저장 시작: 떠난 화면의 삭제는 아직 끝나지 않았다

    act(() => calls.find((c) => c.method === 'delete')!.resolve(null, 204));
    await settle();
    act(() => lastList().reject(new ApiError({ kind: 'network' })));
    await settle();
    expect(latest().list.failed).toBe(true);
    expect(lists()).toHaveLength(3);

    act(() => patches()[0]!.resolve(comment(1, 10, '고친 내용')));
    await settle();
    expect(lists()).toHaveLength(4);
    expect(latest().list.loading).toBe(true);

    act(() => lastList().reject(new ApiError({ kind: 'network' })));
    await settle();
    expect(latest().list.failed).toBe(true);
    await act(() => vi.advanceTimersByTimeAsync(10_000));
    expect(lists()).toHaveLength(4);
  });

  it('떠난 화면의 쓰기 뒤 재조회가 실패하면 실패로 보이고 자동으로 다시 조회하지 않는다', async () => {
    const queryClient = createQueryClient();
    const reentry = await leaveWhileWriting(queryClient, [10, 9], removeOne(10));
    act(() => reentry.resolve(pageBody(1, 1, [10, 9], 1)));
    await settle();
    act(() => calls.find((c) => c.method === 'delete')!.resolve(null, 204));
    await settle();

    act(() => lastList().reject(new ApiError({ kind: 'network' })));
    await settle();
    expect(latest().list.failed).toBe(true);
    expect(latest().list.shown).toBeNull();
    await act(() => vi.advanceTimersByTimeAsync(10_000));
    expect(lists()).toHaveLength(3);
  });
});

export type { Comment };
