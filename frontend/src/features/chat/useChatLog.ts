import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchChatHistory, type ChatMessage } from './chatApi';
import {
  addConfirmedMessage,
  addLiveMessage,
  EMPTY_CHAT_LOG,
  mergeLatestPage,
  mergeOlderPage,
  removeMessage,
  trimChatLog,
  type ChatLog,
} from './chatLog';
import type { ChatSendChannel, ChatSendListener } from './useChatComposer';
import { useChatConnection, type ChatConnectionView } from './useChatConnection';

/** 구독을 기다리는 한도. 넘으면 기록부터 보인다(FE-D148 (2)). */
export const HISTORY_WAIT_MS = 3_000;

export interface ChatLogView {
  log: ChatLog;
  connection: ChatConnectionView;
  /** 로그인 연결이면 true, 읽기 전용이면 false, 연결하기 전이면 null(FE-D159). */
  member: boolean | null;
  /** 입력 영역이 쓰는 전송 통로. */
  channel: ChatSendChannel;
  /** 삭제된 메시지를 목록에서 없애고 다시 보이지 않게 한다(FE-D160). */
  remove: (messageId: number) => void;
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

  const listenerRef = useRef<ChatSendListener | null>(null);
  const remove = useCallback((messageId: number) => setLog((current) => removeMessage(current, messageId)), []);
  const { view: connection, member, send } = useChatConnection(client, broadcastId, {
    onEvent: (event) => {
      if (event.type === 'MESSAGE_DELETED') {
        remove(event.messageId);
        return;
      }
      listenerRef.current?.onMessage(event.message);
      setLog((current) => addLiveMessage(current, event.message));
    },
    onSendError: (error) => listenerRef.current?.onSendError(error),
  });

  const listen = useCallback((listener: ChatSendListener) => {
    listenerRef.current = listener;
    return () => {
      if (listenerRef.current === listener) listenerRef.current = null;
    };
  }, []);
  const addConfirmed = useCallback((message: ChatMessage) => setLog((current) => addConfirmedMessage(current, message)), []);
  const { maxSeen } = log;
  const channel = useMemo(() => ({ send, listen, maxSeen, addConfirmed }), [send, listen, maxSeen, addConfirmed]);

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

  return { log, connection, member, channel, remove, latest, older, retryLatest, loadOlder, trim };
}
