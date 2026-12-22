import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useEffectEvent, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isBroadcastNotFound } from '../broadcast';
import type { Comment, CommentPage } from './commentApi';
import { commentKeys, commentListQuery, replaceInCache, replaceItem } from './commentQueries';

export interface CommentListView {
  /** 지금 요청한 페이지(1부터). 화면에 보이는 페이지는 shown이 기준이다. */
  targetPage: number;
  loading: boolean;
  failed: boolean;
  /** 화면에 보일 응답. 목록·페이지·전체 수는 모두 이 응답 하나에서 읽는다. 조회 중에는 마지막 성공 응답, 실패하면 null이다. */
  shown: CommentPage | null;
  goTo: (page: number) => void;
  reload: () => void;
  /** 쓰기 뒤의 재조회(FE-D183). 현재 페이지가 비었으면 앞 페이지로 옮긴다. */
  reloadAfterWrite: () => void;
  /**
   * 저장된 댓글을 그 방송의 캐시에서 바꾼다(FE-D183, DQ3). 목록에 없으면 끼워 넣지 않는다. 조회 중이면 저장 전 내용을 읽었을 수 있으므로
   * 그 조회를 버리고 다시 조회한다.
   */
  replace: (comment: Comment) => void;
}

/** 조회 요청. 객체가 조회의 신원이다. stepBack이면 빈 페이지를 보이지 않고 앞 페이지를 조회한다. */
interface ListRequest {
  page: number;
  stepBack?: boolean;
}

/**
 * 공개 댓글 목록 조회(FE-D177, FE-D178). 방송이 바뀌면 화면이 key로 새로 마운트해 쓴다.
 *
 * - 첫 진입, 페이지 이동, reload, 쓰기 뒤에만 조회한다. 자동으로 다시 조회하지 않는다(FE-D007).
 * - 조건이 바뀌거나 화면을 떠나면 이전 요청을 취소한다. 취소한 요청의 늦은 결과는 목록·페이지·오류를 바꾸지 않고 방송 없음도 알리지 않는다.
 * - 방송 없음(404 `BROADCAST_NOT_FOUND`)은 알리기만 한다. 방송 삭제를 확정하고 화면을 바꾸는 것은 상위 화면이다.
 *
 * 응답은 Query 캐시(`commentKeys.list`)에만 두고, 이 Hook은 어느 요청이 끝났고 어느 페이지를 보일지만 가진다(RF-D023 (2)·(3), DQ1).
 * - 조회는 이 Hook이 정한 때에만 `fetchQuery`로 한다. 화면은 보일 페이지의 key를 구독해 읽는다(`enabled: false`, 자동 조회 없음).
 * - 다시 들어오면 받아 둔 첫 페이지를 조회 중으로 바로 보인다. 조회 중에는 마지막으로 보인 같은 방송의 페이지를 둔다.
 * - 조회가 실패하면 받아 둔 목록을 정상 응답으로 보이지 않는다.
 */
export function useCommentList(client: ApiClient, broadcastId: number, onBroadcastNotFound: () => void): CommentListView {
  const queryClient = useQueryClient();
  const [request, setRequest] = useState<ListRequest>({ page: 1 });
  /** 마지막으로 끝난 조회와 그때 보일 페이지. 요청 객체가 조회의 신원이라, 지금 요청의 결과가 아니면 조회 중이다. */
  const [result, setResult] = useState<{ request: object; page: number; failed: boolean } | null>(null);
  /** 지금 반영할 조회와 그 페이지. 토큰이 다르면 늦은 결과다. 페이지는 수정 반영 때 취소할 key를 렌더 시점과 관계없이 고르려고 둔다. */
  const active = useRef<{ token: object; page: number } | null>(null);
  const notifyNotFound = useEffectEvent(onBroadcastNotFound);
  /** 보일 페이지. 끝난 조회가 없으면(처음·다시 들어옴) 첫 요청의 페이지다. */
  const shownPage = result?.page ?? request.page;
  const { data } = useQuery({ ...commentListQuery(client, broadcastId, shownPage), enabled: false });
  /**
   * 쓰기 뒤 앞 페이지로 옮기는 동안 보일 목록. 옮기는 중에는 지금 페이지의 캐시가 빈 응답으로 바뀌므로, 시작할 때 보이던 목록을 붙잡아 둔다.
   * 화면 표시용이며 다음 응답이 오면 버린다(서버 데이터의 원본은 캐시다).
   */
  const [held, setHeld] = useState<CommentPage | null>(null);

  useEffect(() => {
    const token = {};
    active.current = { token, page: request.page };
    const options = commentListQuery(client, broadcastId, request.page);
    queryClient.fetchQuery(options).then(
      (page) => {
        if (active.current?.token !== token) return;
        active.current = null;
        // 페이지 번호가 매번 줄어 1페이지에서 끝난다
        if (request.stepBack && page.items.length === 0 && request.page > 1) {
          setRequest({ page: Math.max(1, Math.min(request.page - 1, page.totalPages)), stepBack: true });
        } else {
          setResult({ request, page: request.page, failed: false });
          setHeld(null);
        }
      },
      (error: unknown) => {
        if (active.current?.token !== token) return;
        active.current = null;
        setResult({ request, page: request.page, failed: true });
        setHeld(null);
        if (isBroadcastNotFound(error)) notifyNotFound();
      },
    );
    return () => {
      if (active.current?.token !== token) return;
      active.current = null;
      // 이 Hook만 이 key를 조회하므로 바로 취소한다. 취소는 받아 둔 이전 응답을 되돌려 둘 뿐 지우지 않는다
      void queryClient.cancelQueries({ queryKey: options.queryKey, exact: true });
    };
  }, [client, broadcastId, request, queryClient]);

  const loading = result?.request !== request;
  const failed = !loading && result?.failed === true;
  return {
    targetPage: request.page,
    loading,
    failed,
    // 실패한 뒤에는 다음 응답 전까지 받아 둔 목록을 보이지 않는다
    shown: result?.failed === true ? null : loading && held !== null ? held : (data ?? null),
    goTo: (page) => setRequest({ page }),
    reload: () => setRequest(({ page }) => ({ page })),
    reloadAfterWrite: () => {
      if (result?.failed !== true && data !== undefined) setHeld((current) => current ?? data);
      setRequest(({ page }) => ({ page, stepBack: true }));
    },
    replace: (comment) => {
      // 저장을 시작한 뒤 조회 페이지가 바뀌었을 수 있어(앞 페이지로 옮기기) 렌더 시점의 요청이 아니라 지금 진행 중인 조회를 본다
      const fetching = active.current;
      if (fetching !== null) {
        // effect 정리는 다시 그린 뒤에야 취소한다. 그 전에 온 이전 응답이 저장 결과를 덮지 않게 여기서 바로 취소한다.
        // 취소의 이전 상태 복원은 cancel 호출 안에서 끝나므로 아래 반영이 복원에 지워지지 않는다
        active.current = null;
        void queryClient.cancelQueries({ queryKey: commentKeys.list(broadcastId, fetching.page), exact: true });
      }
      replaceInCache(queryClient, broadcastId, comment);
      setHeld((current) => current && replaceItem(current, comment));
      if (fetching !== null) setRequest(({ page, stepBack = false }) => ({ page, stepBack }));
    },
  };
}
