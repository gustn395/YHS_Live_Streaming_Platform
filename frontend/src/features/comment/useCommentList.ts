import { useEffect, useEffectEvent, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isBroadcastNotFound } from '../broadcast/broadcastApi';
import { fetchComments, type Comment, type CommentPage } from './commentApi';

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
   * 저장된 댓글을 보이는 목록에서 바꾼다(FE-D183). 목록에 없으면 끼워 넣지 않는다. 조회 중이면 저장 전 내용을 읽었을 수 있으므로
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
 */
export function useCommentList(client: ApiClient, broadcastId: number, onBroadcastNotFound: () => void): CommentListView {
  const [request, setRequest] = useState<ListRequest>({ page: 1 });
  /** 마지막으로 끝난 조회. 요청 객체가 조회의 신원이라, 지금 요청의 결과가 아니면 조회 중이다. */
  const [result, setResult] = useState<{ request: object; data: CommentPage | null } | null>(null);
  const inFlight = useRef<AbortController | null>(null);
  const notifyNotFound = useEffectEvent(onBroadcastNotFound);

  useEffect(() => {
    const controller = new AbortController();
    inFlight.current = controller;
    fetchComments(client, broadcastId, request.page, controller.signal).then(
      (data) => {
        if (controller.signal.aborted) return;
        inFlight.current = null;
        // 페이지 번호가 매번 줄어 1페이지에서 끝난다
        if (request.stepBack && data.items.length === 0 && request.page > 1) {
          setRequest({ page: Math.max(1, Math.min(request.page - 1, data.totalPages)), stepBack: true });
        } else setResult({ request, data });
      },
      (error: unknown) => {
        if (controller.signal.aborted) return;
        inFlight.current = null;
        setResult({ request, data: null });
        if (isBroadcastNotFound(error)) notifyNotFound();
      },
    );
    return () => controller.abort();
  }, [client, broadcastId, request]);

  const loading = result?.request !== request;
  return {
    targetPage: request.page,
    loading,
    failed: !loading && result?.data === null,
    shown: result?.data ?? null,
    goTo: (page) => setRequest({ page }),
    reload: () => setRequest(({ page }) => ({ page })),
    reloadAfterWrite: () => setRequest(({ page }) => ({ page, stepBack: true })),
    replace: (comment) => {
      setResult((current) => {
        if (current?.data == null) return current;
        return { ...current, data: { ...current.data, items: current.data.items.map((item) => (item.id === comment.id ? comment : item)) } };
      });
      if (inFlight.current !== null) {
        // effect 정리는 다시 그린 뒤에야 취소한다. 그 전에 온 이전 응답이 저장 결과를 덮지 않게 여기서 바로 취소한다
        inFlight.current.abort();
        setRequest(({ page, stepBack = false }) => ({ page, stepBack }));
      }
    },
  };
}
