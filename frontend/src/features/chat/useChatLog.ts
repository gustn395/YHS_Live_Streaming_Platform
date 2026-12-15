import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchChatHistory } from './chatApi';
import { addLiveMessage, EMPTY_CHAT_LOG, mergeLatestPage, mergeOlderPage, trimChatLog, type ChatLog } from './chatLog';
import { useChatConnection, type ChatConnectionView } from './useChatConnection';

/** 구독을 기다리는 한도. 넘으면 기록부터 보인다(FE-D148 (2)). */
export const HISTORY_WAIT_MS = 3_000;

export interface ChatLogView {
  log: ChatLog;
  connection: ChatConnectionView;
  /** 최신 페이지 조회. 첫 조회 전에는 loading이다. */
  latest: 'loading' | 'idle' | 'failed';
  /** 이전 기록 조회. */
  older: 'loading' | 'idle' | 'failed';
  retryLatest: () => void;
  loadOlder: () => void;
  /** 보관 제한을 적용한다. 맨 아래를 볼 때만 부른다(FE-D150 (2)). */
  trim: () => void;
}

/**
 * 채팅 패널의 메시지(FE-D148~FE-D150). 방송이 바뀌면 화면이 key로 새로 마운트해 쓴다.
 *
 * - 구독을 먼저 하고 연결되면 최신 페이지를 조회한다. 3초 안에 연결되지 않거나 연결이 실패하면 기록부터 조회하고, 뒤늦게 연결되면 한 번 더
 *   조회한다. 연결 전에 시작한 조회는 구독 전 시점의 결과라서, 연결되면 취소하고 새로 조회한다.
 * - 요청은 종류마다 하나이고 `AbortController`가 그 요청의 신원이다. 취소했어도 응답이 올 수 있으므로, 응답 때 아직 현재 요청인지 확인한다.
 */
export function useChatLog(client: ApiClient, broadcastId: number): ChatLogView {
  const [log, setLog] = useState(EMPTY_CHAT_LOG);
  const [latest, setLatest] = useState<ChatLogView['latest']>('loading');
  const [older, setOlder] = useState<ChatLogView['older']>('idle');
  const latestRef = useRef<AbortController | null>(null);
  const olderRef = useRef<AbortController | null>(null);
  const requestedRef = useRef(false);

  const connection = useChatConnection(client, broadcastId, (event) => {
    // 삭제 알림 반영은 CH-FE-03이다
    if (event.type === 'CHAT_MESSAGE') setLog((current) => addLiveMessage(current, event.message));
  });

  const loadLatest = useCallback(() => {
    latestRef.current?.abort();
    const mine = new AbortController();
    latestRef.current = mine;
    requestedRef.current = true;
    setLatest('loading');
    fetchChatHistory(client, broadcastId, {}, mine.signal).then(
      (page) => {
        if (latestRef.current !== mine) return;
        latestRef.current = null;
        setLog((current) => mergeLatestPage(current, page));
        setLatest('idle');
      },
      () => {
        if (latestRef.current !== mine) return;
        latestRef.current = null;
        setLatest('failed');
      },
    );
  }, [client, broadcastId]);

  const { status } = connection;
  useEffect(() => {
    if (status === 'connecting') {
      const timer = setTimeout(loadLatest, HISTORY_WAIT_MS);
      return () => clearTimeout(timer);
    }
    if (status === 'connected' || !requestedRef.current) loadLatest();
    return undefined;
  }, [status, loadLatest]);

  useEffect(
    () => () => {
      for (const ref of [latestRef, olderRef]) {
        ref.current?.abort();
        ref.current = null;
      }
    },
    [],
  );

  const retryLatest = () => {
    if (latestRef.current === null) loadLatest();
  };

  const loadOlder = () => {
    const before = log.cursor;
    if (before === null || olderRef.current !== null) return;
    const mine = new AbortController();
    olderRef.current = mine;
    setOlder('loading');
    fetchChatHistory(client, broadcastId, { before }, mine.signal).then(
      (page) => {
        if (olderRef.current !== mine) return;
        olderRef.current = null;
        setLog((current) => mergeOlderPage(current, before, page));
        setOlder('idle');
      },
      () => {
        if (olderRef.current !== mine) return;
        olderRef.current = null;
        setOlder('failed');
      },
    );
  };

  const trim = useCallback(() => setLog(trimChatLog), []);

  return { log, connection, latest, older, retryLatest, loadOlder, trim };
}
