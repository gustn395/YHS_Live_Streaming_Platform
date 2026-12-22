import { queryOptions, type QueryClient } from '@tanstack/react-query';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchComments, type Comment, type CommentPage } from './commentApi';

/**
 * comment Query Key(RF-D023 (4)). 첫 요소는 모듈 이름이고, 방송 ID 다음에 화면 기준 페이지(1부터)가 온다.
 * 방송별 prefix로 그 방송의 페이지 캐시만 고르고 다른 방송의 캐시는 건드리지 않는다.
 */
export const commentKeys = {
  broadcast: (broadcastId: number) => ['comment', 'list', broadcastId] as const,
  list: (broadcastId: number, page: number) => ['comment', 'list', broadcastId, page] as const,
};

export const commentListQuery = (client: ApiClient, broadcastId: number, page: number) =>
  queryOptions({
    queryKey: commentKeys.list(broadcastId, page),
    queryFn: ({ signal }) => fetchComments(client, broadcastId, page, signal),
  });

/**
 * 작성·삭제 뒤 그 방송의 비활성 페이지 캐시를 지운다(RF-D023 (6)의 무효화를 DQ3대로 적용). 보이는 페이지는 쓰기 뒤 재조회(FE-D183)가 바꾼다.
 * 조회 중인 페이지는 지우지 않는다. 지우면 그 조회가 취소돼 목록 조회의 실패처럼 끝나고, 쓰기 뒤 재조회가 어차피 그 조회를 대신한다.
 */
export const dropInactivePages = (queryClient: QueryClient, broadcastId: number) =>
  queryClient.removeQueries({
    queryKey: commentKeys.broadcast(broadcastId),
    predicate: (query) => query.getObserversCount() === 0 && query.state.fetchStatus === 'idle',
  });

/** 저장된 댓글을 그 방송의 페이지 캐시 가운데 그 댓글이 든 것에서만 바꾼다(RF-D023 (6), DQ3). 없으면 끼워 넣지 않는다. */
export function replaceInCache(queryClient: QueryClient, broadcastId: number, comment: Comment) {
  queryClient.setQueriesData<CommentPage>({ queryKey: commentKeys.broadcast(broadcastId) }, (page) =>
    page === undefined ? page : replaceItem(page, comment),
  );
}

export const replaceItem = (page: CommentPage, comment: Comment): CommentPage =>
  page.items.some((item) => item.id === comment.id) ? { ...page, items: page.items.map((item) => (item.id === comment.id ? comment : item)) } : page;
