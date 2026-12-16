import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchChatHistory, type ChatMessage } from './chatApi';
import {
  addConfirmedMessage,
  addLiveMessage,
  applyRecoveredPage,
  EMPTY_CHAT_LOG,
  endLiveSession,
  mergeLatestPage,
  mergeOlderPage,
  rebuildFromLatest,
  removeMessage,
  startLiveSession,
  trimChatLog,
  type ChatLog,
} from './chatLog';
import { recoverMissed } from './chatRecovery';
import type { ChatSendChannel, ChatSendListener } from './useChatComposer';
import { useChatConnection, type ChatConnectionView } from './useChatConnection';

/** 구독을 기다리는 한도. 넘으면 기록부터 보인다(FE-D148 (2)). */
export const HISTORY_WAIT_MS = 3_000;

/** 시청자들의 조회가 한꺼번에 몰리지 않게 나누는 폭(FE-D162 (2), FE-D163 (2)). */
export const SPREAD_MS = 1_000;
const spread = () => Math.random() * SPREAD_MS;

export interface ChatLogOptions {
  /** 방송이 ENDED로 확인됐다. 연결하지 않고 기록만 조회한다(FE-D163). */
  ended: boolean;
  /** 방송 상태를 REST로 다시 확인할 때다. 값은 주지 않는다(FE-D162). */
  onStatusSignal: () => void;
  onBroadcastDeleted: () => void;
}

export interface ChatLogView {
  log: ChatLog;
  connection: ChatConnectionView;
  /** 이 연결의 복구가 끝나거나 멈췄다. 연결됐어도 그 전에는 보낼 수 없다(FE-D167 (6)). */
  synced: boolean;
  canReconnect: boolean;
  reconnect: () => void;
  /** 입력 영역이 쓰는 전송 통로. */
  channel: ChatSendChannel;
  /** 삭제된 메시지를 목록에서 없애고 다시 보이지 않게 한다(FE-D160). */
  remove: (messageId: number) => void;
  /** 최신 기록 조회나 복구. 첫 조회 전에는 loading이다. */
  latest: 'loading' | 'idle' | 'failed';
  /** 이전 기록 조회. */
  older: 'loading' | 'idle' | 'failed';
  /** 실패한 조회를 다시 한다. 연결돼 있으면 처음부터 다시 복구한다(FE-D167 (5)). */
  retryLatest: () => void;
  loadOlder: () => void;
  /** 보관 제한을 적용한다. 맨 아래를 볼 때만 부른다(FE-D150 (2)). */
  trim: () => void;
}

/**
 * 채팅 패널의 메시지(FE-D148~FE-D150, 복구 FE-D167). 방송이 바뀌면 화면이 key로 새로 마운트해 쓴다.
 *
 * - 구독이 확인될 때마다 복구한다. 최신 기록을 받은 적이 없거나 화면이 비었으면 최신 30건, 아니면 가장 오래된 메시지부터 `after`로 조회한다.
 * - 3초 안에 연결되지 않거나 연결이 실패하면 기록부터 보인다. 구독 전 시점의 결과이므로, 연결되면 다시 맞춘다.
 * - 최신 조회와 복구는 합쳐서 하나, 이전 기록은 따로 하나다. `AbortController`가 그 요청의 신원이고, 취소했어도 응답이 올 수 있어 응답 때
 *   아직 현재 요청인지 확인한다. 이전 기록은 커서만, 복구는 목록의 나머지만 바꾸므로 서로의 구간을 건드리지 않는다.
 */
export function useChatLog(client: ApiClient, broadcastId: number, { ended, onStatusSignal, onBroadcastDeleted }: ChatLogOptions): ChatLogView {
  const [log, setLog] = useState(EMPTY_CHAT_LOG);
  const [latest, setLatest] = useState<ChatLogView['latest']>('loading');
  const [older, setOlder] = useState<ChatLogView['older']>('idle');
  /** 복구가 끝나거나 멈춘 연결의 번호. */
  const [syncedId, setSyncedId] = useState<number | null>(null);
  /** 비동기 처리가 읽는 최신 log. 모든 변경은 update를 거친다. */
  const logRef = useRef(EMPTY_CHAT_LOG);
  const latestRef = useRef<AbortController | null>(null);
  const olderRef = useRef<AbortController | null>(null);
  /** 연결 없이 하는 첫 조회를 이미 했다. */
  const requestedRef = useRef(false);
  const openedRef = useRef(false);
  /** 지금 연결의 복구를 끝까지 마쳤다. */
  const recoveredRef = useRef(false);
  /** 종료된 방송의 마지막 조회를 시작했다. */
  const finalRef = useRef(false);
  const signalTimerRef = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const onStatusSignalRef = useRef(onStatusSignal);
  useEffect(() => {
    onStatusSignalRef.current = onStatusSignal;
  });

  const update = useCallback((change: (current: ChatLog) => ChatLog) => {
    logRef.current = change(logRef.current);
    setLog(logRef.current);
  }, []);

  /** 기다리는 신호가 있으면 합친다. */
  const signalStatus = () => {
    if (signalTimerRef.current !== undefined) return;
    signalTimerRef.current = setTimeout(() => {
      signalTimerRef.current = undefined;
      onStatusSignalRef.current();
    }, spread());
  };

  const listenerRef = useRef<ChatSendListener | null>(null);
  const remove = useCallback((messageId: number) => update((current) => removeMessage(current, messageId)), [update]);
  const { view: connection, send, canReconnect, reconnect } = useChatConnection(
    client,
    broadcastId,
    {
      onEvent: (event) => {
        if (event.type === 'CHAT_MESSAGE') {
          listenerRef.current?.onMessage(event.message);
          update((current) => addLiveMessage(current, event.message));
        } else if (event.type === 'MESSAGE_DELETED') remove(event.messageId);
        else if (event.type === 'BROADCAST_DELETED') onBroadcastDeleted();
        else signalStatus();
      },
      onSendError: (error) => listenerRef.current?.onSendError(error),
      onOpen: () => update(startLiveSession),
      onDenied: signalStatus,
    },
    ended,
  );

  const listen = useCallback((listener: ChatSendListener) => {
    listenerRef.current = listener;
    return () => {
      if (listenerRef.current === listener) listenerRef.current = null;
    };
  }, []);
  const addConfirmed = useCallback((message: ChatMessage) => update((current) => addConfirmedMessage(current, message)), [update]);
  const { maxSeen } = log;
  const channel = useMemo(() => ({ send, listen, maxSeen, addConfirmed }), [send, listen, maxSeen, addConfirmed]);

  const beginLatest = useCallback(() => {
    latestRef.current?.abort();
    const mine = new AbortController();
    latestRef.current = mine;
    return mine;
  }, []);
  /** 끝난 연결의 복구를 버린다. 기록을 받은 적이 없으면 이어서 최신 기록을 조회하므로 loading이다. */
  const cancelSync = useCallback(() => {
    const running = latestRef.current;
    running?.abort();
    latestRef.current = null;
    if (recoveredRef.current) update(endLiveSession);
    recoveredRef.current = false;
    if (!logRef.current.loaded) setLatest('loading');
    else if (running !== null) setLatest('idle');
  }, [update]);

  /** 연결과 관계없는 최신 기록 한 번. final은 방송이 끝난 뒤의 마지막 조회라서 전송 결과 확인도 여기서 끝낸다(FE-D166 (3)). */
  const loadLatest = useCallback(
    (final = false) => {
      const mine = beginLatest();
      requestedRef.current = true;
      if (final) finalRef.current = true;
      const finish = (next: 'idle' | 'failed') => {
        latestRef.current = null;
        setLatest(next);
        if (final) listenerRef.current?.onChecked('checked');
      };
      fetchChatHistory(client, broadcastId, {}, mine.signal).then(
        (page) => {
          if (latestRef.current !== mine) return;
          update((current) => mergeLatestPage(current, page));
          listenerRef.current?.onPage(page);
          finish('idle');
        },
        () => {
          if (latestRef.current === mine) finish('failed');
        },
      );
    },
    [client, broadcastId, beginLatest, update],
  );

  const startOlder = useCallback(() => {
    const before = logRef.current.cursor;
    if (before === null) return;
    const mine = new AbortController();
    olderRef.current = mine;
    setOlder('loading');
    fetchChatHistory(client, broadcastId, { before }, mine.signal).then(
      (page) => {
        if (olderRef.current !== mine) return;
        olderRef.current = null;
        update((current) => mergeOlderPage(current, before, page));
        setOlder('idle');
      },
      () => {
        if (olderRef.current !== mine) return;
        olderRef.current = null;
        setOlder('failed');
      },
    );
  }, [client, broadcastId, update]);

  /** 구독이 확인된 연결의 복구(FE-D167). */
  const sync = useCallback(
    (connectionId: number) => {
      const mine = beginLatest();
      const isMine = () => latestRef.current === mine;
      requestedRef.current = false;
      recoveredRef.current = false;
      const finish = (next: 'idle' | 'failed') => {
        latestRef.current = null;
        setLatest(next);
        setSyncedId(connectionId);
        recoveredRef.current = next === 'idle';
        listenerRef.current?.onChecked(next === 'idle' ? 'checked' : 'unchecked');
      };
      const fail = () => {
        if (isMine()) finish('failed');
      };
      const rebuild = () => {
        fetchChatHistory(client, broadcastId, {}, mine.signal).then((page) => {
          if (!isMine()) return;
          update((current) => rebuildFromLatest(current, page));
          listenerRef.current?.onPage(page);
          finish('idle');
        }, fail);
      };

      // 구독 전에 시작한 이전 기록 조회는 그 뒤의 삭제를 모를 수 있다. 같은 커서로 다시 조회한다
      if (olderRef.current !== null) {
        olderRef.current.abort();
        startOlder();
      }
      const { loaded, messages } = logRef.current;
      const oldest = messages[0];
      if (!loaded || oldest === undefined) {
        rebuild();
        return;
      }
      const candidates = new Set(messages.map((m) => m.messageId));
      recoverMissed(client, broadcastId, oldest.messageId - 1, mine.signal, (after, page) => {
        if (!isMine()) return;
        update((current) => applyRecoveredPage(current, after, page, candidates));
        listenerRef.current?.onPage(page);
      }).then((outcome) => {
        if (!isMine()) return;
        if (outcome === 'exceeded') rebuild();
        else finish('idle');
      }, fail);
    },
    [client, broadcastId, beginLatest, startOlder, update],
  );

  const { status } = connection;
  const connectionId = connection.status === 'connected' ? connection.id : null;
  useEffect(() => {
    if (connectionId !== null) {
      sync(connectionId);
      return cancelSync;
    }
    listenerRef.current?.onInterrupted();
    if (status === 'closed') {
      // 끝나기 전에 시작한 조회는 마지막 조회로 대신한다
      latestRef.current?.abort();
      latestRef.current = null;
      if (!openedRef.current) {
        loadLatest(true);
        return undefined;
      }
      const timer = setTimeout(() => {
        // 기다리는 동안 사용자가 다시 시도를 눌렀으면 그 조회가 마지막 조회다
        if (finalRef.current) return;
        setLatest('loading');
        loadLatest(true);
      }, spread());
      return () => clearTimeout(timer);
    }
    openedRef.current = true;
    if (status === 'stopped') listenerRef.current?.onChecked('unchecked');
    if (logRef.current.loaded || requestedRef.current) return undefined;
    if (status !== 'connecting') {
      loadLatest();
      return undefined;
    }
    const timer = setTimeout(() => loadLatest(), HISTORY_WAIT_MS);
    return () => clearTimeout(timer);
  }, [status, connectionId, sync, cancelSync, loadLatest]);

  useEffect(
    () => () => {
      clearTimeout(signalTimerRef.current);
      signalTimerRef.current = undefined;
      for (const ref of [latestRef, olderRef]) {
        ref.current?.abort();
        ref.current = null;
      }
    },
    [],
  );

  const retryLatest = () => {
    if (latestRef.current !== null) return;
    setSyncedId(null);
    setLatest('loading');
    if (connectionId !== null) sync(connectionId);
    else loadLatest(status === 'closed');
  };
  const loadOlder = () => {
    if (olderRef.current === null) startOlder();
  };
  const trim = useCallback(() => update(trimChatLog), [update]);

  const synced = connectionId !== null && syncedId === connectionId;
  return {
    log,
    connection,
    synced,
    canReconnect,
    reconnect,
    channel,
    remove,
    // 연결됐는데 복구가 끝나지 않았으면 조회 중이다
    latest: connectionId !== null && !synced ? 'loading' : latest,
    older,
    retryLatest,
    loadOlder,
    trim,
  };
}
