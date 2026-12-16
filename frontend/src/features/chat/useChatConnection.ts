import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { principalMemberId } from '../auth/memberAuthApi';
import { useAuth } from '../auth/useAuth';
import type { MemberProfileContextValue } from '../profile/memberProfileContext';
import { useMemberProfile } from '../profile/useMemberProfile';
import { openChatConnection, type ChatConnection } from './chatConnection';
import { createReconnector, type Reconnector } from './chatReconnect';
import type { ChatSendError } from './chatSend';
import type { ChatTopicEvent } from './chatTopic';

/** 서버가 구독·전송을 거부했다는 ERROR code(stomp-protocol 4장). 다시 시도해도 같다. */
const ACCESS_DENIED = 'AUTH_ACCESS_DENIED';

/**
 * 화면이 보는 연결 상태(FE-D164). connected는 구독이 확인된 상태이고 놓친 메시지의 복구가 끝났다는 뜻은 아니다. id는 연결마다 다르고,
 * member는 확인된 회원의 로그인 연결인지다(아니면 읽기 전용). reconnecting은 대기·보류·재시도, stopped는 사용자가 다시 시작해야 하는 상태,
 * closed는 종료된 방송이라 연결하지 않는 상태다. unreachable은 멈추게 한 마지막 실패가 CONNECTED 전의 원인 불명 끊김인지다(FE-D173 (2)).
 */
export type ChatConnectionView =
  | { status: 'connecting' | 'reconnecting' | 'closed' }
  | { status: 'stopped'; connectFailed: boolean }
  | { status: 'connected'; id: number; member: boolean };

export interface ChatConnectionHandlers {
  onEvent: (event: ChatTopicEvent) => void;
  onSendError: (error: ChatSendError) => void;
  /** 연결 하나를 열기 직전이다. 이 뒤의 이벤트는 새 연결에서 온 것이다. */
  onOpen: () => void;
  /** 서버가 이 방송의 채팅을 거부해 멈췄다. */
  onDenied: () => void;
}

export interface ChatConnectionControl {
  view: ChatConnectionView;
  /** 보냈으면 true(FE-D159 (3)). */
  send: (content: string, clientMessageId: string) => boolean;
  /** 사용자가 다시 연결할 수 있다: 재연결이 멈췄거나, 회원을 확인하지 못해 읽기 전용이다(FE-D165 (4)). */
  canReconnect: boolean;
  reconnect: () => void;
}

const CONNECTING: ChatConnectionView = { status: 'connecting' };
const CLOSED: ChatConnectionView = { status: 'closed' };

const environmentBlocked = () => document.visibilityState === 'hidden' || !navigator.onLine;

/**
 * 방송 화면 하나가 소유하는 채팅 연결(FE-D142·FE-D163~FE-D165). 방송·인증 세대가 바뀌거나, 방송이 끝나거나, 화면을 떠나면 연결·시도·타이머를
 * 모두 정리한다. 세대가 바뀌면 새 신분으로 처음부터 다시 연결한다. 같은 회원의 토큰 갱신은 세대를 바꾸지 않으므로 연결을 유지한다.
 *
 * 연결의 신분은 핸드셰이크 때 정해지므로(CH-D015) 시도마다 바깥 MemberProfileProvider의 회원 확인(만료면 공통 절차로 갱신)을 거친다.
 * 첫 시도는 그 Provider가 이번 진입에서 현재 세대로 한 확인을 그대로 쓴다: Provider는 방송마다 새로 마운트되고 다른 세대의 결과는 주지 않는다.
 */
export function useChatConnection(client: ApiClient, broadcastId: number, handlers: ChatConnectionHandlers, ended: boolean): ChatConnectionControl {
  const { state: auth } = useAuth();
  const epoch = auth.epoch;
  const profile = useMemberProfile();
  const needsCheck = auth.status === 'authenticated' && principalMemberId(auth.principal) !== null;
  // 초기화가 일시 오류로 끝나면 이 화면에서는 저절로 회복되지 않는다. 확인하지 못한 것으로 보고 읽기 전용으로 연다(FE-D159 (2))
  const initialized = auth.status !== 'initializing' || auth.initError !== null;
  const [view, setView] = useState<ChatConnectionView>(CONNECTING);

  const handlersRef = useRef(handlers);
  const profileRef = useRef(profile);
  const connectionRef = useRef<ChatConnection | null>(null);
  const reconnectorRef = useRef<Reconnector | null>(null);
  const connectionSeqRef = useRef(0);
  /** 회원 확인을 기다리는 시도. 확인 상태가 바뀔 때마다 부른다. */
  const checkRef = useRef<((value: MemberProfileContextValue) => void) | null>(null);

  // 아래 연결 Effect보다 먼저 선언해 같은 렌더의 값을 쓰게 한다
  useEffect(() => {
    handlersRef.current = handlers;
  });
  useEffect(() => {
    profileRef.current = profile;
    checkRef.current?.(profile);
  }, [profile]);

  useEffect(() => {
    if (!initialized || ended) return undefined;
    let member = false;
    /** 마지막으로 끝난 시도가 CONNECTED를 받지 못했다. */
    let connectFailed = false;
    const reconnector = createReconnector({
      blocked: environmentBlocked,
      onPhase: (phase) => {
        if (phase === 'connected') {
          connectionSeqRef.current += 1;
          setView({ status: 'connected', id: connectionSeqRef.current, member });
        } else if (phase === 'stopped') setView({ status: 'stopped', connectFailed });
        else setView({ status: phase });
      },
      attempt: (first, events) => {
        let connection: ChatConnection | null = null;
        const open = (confirmed: boolean) => {
          member = confirmed;
          handlersRef.current.onOpen();
          connection = openChatConnection({
            client,
            broadcastId,
            onEvent: (event) => handlersRef.current.onEvent(event),
            ...(confirmed ? { onSendError: (error: ChatSendError) => handlersRef.current.onSendError(error) } : {}),
            onStateChange: (state) => {
              if (state.status === 'connected') events.connected();
              if (state.status !== 'ended') return;
              connectFailed = state.cause === 'connect-failed';
              if (state.cause === 'server-error' && state.code === ACCESS_DENIED) {
                events.denied();
                handlersRef.current.onDenied();
              } else {
                events.failed();
              }
            },
          });
          connectionRef.current = connection;
        };
        const settle = (value: MemberProfileContextValue) => {
          if (value.status === 'loading') return;
          checkRef.current = null;
          open(value.status === 'ready');
        };

        if (!needsCheck) {
          open(false);
        } else if (first) {
          checkRef.current = settle;
          settle(profileRef.current);
        } else {
          // checkRef는 값이 바뀔 때만 불리므로, 확인이 빨리 끝나 loading이 그려지지 않아도 이전 결과로 열지 않는다
          checkRef.current = settle;
          profileRef.current.retry();
        }
        return () => {
          checkRef.current = null;
          connection?.close();
          if (connectionRef.current === connection) connectionRef.current = null;
        };
      },
    });
    reconnectorRef.current = reconnector;
    const onEnvironment = () => reconnector.environmentChanged();
    document.addEventListener('visibilitychange', onEnvironment);
    window.addEventListener('online', onEnvironment);
    window.addEventListener('offline', onEnvironment);
    reconnector.start();
    return () => {
      document.removeEventListener('visibilitychange', onEnvironment);
      window.removeEventListener('online', onEnvironment);
      window.removeEventListener('offline', onEnvironment);
      reconnector.dispose();
      reconnectorRef.current = null;
    };
  }, [client, broadcastId, epoch, needsCheck, initialized, ended]);

  const send = useCallback((content: string, clientMessageId: string) => connectionRef.current?.send(content, clientMessageId) ?? false, []);
  const reconnect = useCallback(() => reconnectorRef.current?.restart(), []);

  const canReconnect = !ended && (view.status === 'stopped' || (view.status === 'connected' && !view.member && needsCheck));
  return { view: ended ? CLOSED : view, send, canReconnect, reconnect };
}
