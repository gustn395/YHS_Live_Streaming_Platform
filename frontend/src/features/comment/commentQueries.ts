import { queryOptions, skipToken, type QueryClient } from '@tanstack/react-query';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchComments, type Comment, type CommentPage } from './commentApi';

/**
 * comment Query Key(RF-D023 (4)). 첫 요소는 모듈 이름이고, 방송 ID 다음에 화면 기준 페이지(1부터)가 온다.
 * 방송별 prefix로 그 방송의 페이지 캐시만 고르고 다른 방송의 캐시는 건드리지 않는다.
 */
export const commentKeys = {
  broadcast: (broadcastId: number) => ['comment', 'list', broadcastId] as const,
  list: (broadcastId: number, page: number) => ['comment', 'list', broadcastId, page] as const,
  /** 쓰기 표지. 목록 prefix 밖에 둬 페이지 캐시를 지워도 표지는 남고, 표지를 바꿔도 페이지 캐시는 그대로다. */
  writes: (broadcastId: number) => ['comment', 'writes', broadcastId] as const,
};

export const commentListQuery = (client: ApiClient, broadcastId: number, page: number) =>
  queryOptions({
    queryKey: commentKeys.list(broadcastId, page),
    queryFn: ({ signal }) => fetchComments(client, broadcastId, page, signal),
  });

/**
 * 쓰기 표지(RF-D027). 목록이 아직 반영하지 않은 쓰기가 커밋됐다는 표시이고, 값은 같은지만 본다(순서·크기 비교 없음).
 * 표지가 없어지거나(GC·제거·초기화) 새로 생겨도 시작 때와 다르면 '바뀜'이므로, 이전 조회를 유효한 결과로 보지 않는 쪽으로만 틀린다.
 * 목록 Hook이 구독하는 동안에는 GC되지 않는다.
 */
export type WriteMark = symbol | undefined;

export const writeMarkQuery = (broadcastId: number) =>
  queryOptions<symbol>({ queryKey: commentKeys.writes(broadcastId), queryFn: skipToken });

export const readWriteMark = (queryClient: QueryClient, broadcastId: number): WriteMark =>
  queryClient.getQueryData(writeMarkQuery(broadcastId).queryKey);

/**
 * 그 방송 목록의 진행 중 조회를 취소하고 쓰기 표지를 바꾼다. 보는 화면의 목록 Hook이 표지 전에 시작한 조회를 1회 다시 보낸다.
 * apply는 취소 뒤, 표지 전에 한다. 취소의 이전 상태 복원은 cancel 호출 안에서 끝나므로 apply의 반영이 복원에 지워지지 않는다.
 */
export function markListStale(queryClient: QueryClient, broadcastId: number, apply?: () => void) {
  void queryClient.cancelQueries({ queryKey: commentKeys.broadcast(broadcastId) });
  apply?.();
  queryClient.setQueryData(writeMarkQuery(broadcastId).queryKey, Symbol('comment-write'));
}

/**
 * 화면을 떠난 뒤 끝난 쓰기(작성·수정·삭제, RF-D027). 그 응답이 마지막 커밋이라는 보장이 없어 본문을 캐시에 쓰지 않고,
 * 비활성 페이지 캐시를 지우고 보는 화면이 다시 조회하게 한다.
 */
export const settleAwayWrite = (queryClient: QueryClient, broadcastId: number) =>
  markListStale(queryClient, broadcastId, () => dropInactivePages(queryClient, broadcastId));

/**
 * 작성·삭제 뒤 그 방송의 비활성 페이지 캐시를 지운다(RF-D023 (6)의 무효화를 DQ3대로 적용). 보이는 페이지는 쓰기 뒤 재조회(FE-D183)가 바꾼다.
 * 조회 중인 페이지는 지우지 않는다. 지우면 그 조회가 취소돼 목록 조회의 실패처럼 끝나고, 쓰기 뒤 재조회가 어차피 그 조회를 대신한다.
 * 이탈 경로(settleAwayWrite)는 먼저 취소하므로 조회 중이던 페이지도 여기서 지워진다. 그 조회를 시작한 화면은 표지가 바뀌어 같은 요청을 다시 보낸다.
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
