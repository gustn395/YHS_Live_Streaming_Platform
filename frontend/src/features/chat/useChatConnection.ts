import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { principalMemberId } from '../auth/memberAuthApi';
import { useAuth } from '../auth/useAuth';
import { useMemberProfile } from '../profile/useMemberProfile';
import { openChatConnection, type ChatConnection, type ChatConnectionState } from './chatConnection';
import type { ChatSendError } from './chatSend';
import type { ChatTopicEvent } from './chatTopic';

/** 화면이 보는 연결 상태. `auth-changed`는 인증 세대가 바뀌어 닫은 것이고 다시 열지 않는다(재연결은 CH-FE-04). */
export type ChatConnectionView = ChatConnectionState | { status: 'ended'; cause: 'auth-changed' };

export interface ChatConnectionHandlers {
  onEvent: (event: ChatTopicEvent) => void;
  onSendError: (error: ChatSendError) => void;
}

export interface ChatConnectionControl {
  view: ChatConnectionView;
  /** 확인된 회원의 로그인 연결이면 true, 읽기 전용이면 false, 아직 연결하기 전이면 null. */
  member: boolean | null;
  /** 보냈으면 true(FE-D159 (3)). */
  send: (content: string, clientMessageId: string) => boolean;
}

/**
 * 방송 화면 하나가 소유하는 채팅 연결(FE-D142). 방송이 바뀌거나 화면을 떠나면 정리하고, 인증 세대가 바뀌면 닫는다.
 * 세대 변경은 새 연결을 만들지 않는다: 연결 Effect는 방송·Client에만 반응하고, 세대는 따로 보고 닫기만 한다.
 * 연결의 로그인 여부는 핸드셰이크 때 정해지므로(CH-D015) 인증 초기화가 끝난 뒤에 연다. 로그인 상태면 바깥의 MemberProfileProvider가
 * 회원을 확인(만료면 공통 절차로 갱신)한 뒤에 열고, 확인하지 못하면 읽기 전용으로 연다(FE-D159). 인증 처리는 모두 그 Provider가 한다.
 */
export function useChatConnection(client: ApiClient, broadcastId: number, handlers: ChatConnectionHandlers): ChatConnectionControl {
  const { state: auth } = useAuth();
  const epoch = auth.epoch;
  const { status: profile } = useMemberProfile();
  const needsCheck = auth.status === 'authenticated' && principalMemberId(auth.principal) !== null;
  // 초기화가 일시 오류로 끝나면 이 화면에서는 저절로 회복되지 않는다. 확인하지 못한 것으로 보고 읽기 전용으로 연다(FE-D159 (2))
  const initialized = auth.status !== 'initializing' || auth.initError !== null;
  const checked = initialized && (!needsCheck || profile !== 'loading');
  // 연결 방식은 방송마다 한 번만 정한다. 그 뒤의 회원 확인·인증 변화로 다시 열지 않는다
  const [mode, setMode] = useState<{ broadcastId: number; member: boolean } | null>(null);
  if (checked && mode?.broadcastId !== broadcastId) setMode({ broadcastId, member: needsCheck && profile === 'ready' });
  const member = mode?.broadcastId === broadcastId ? mode.member : null;
  const [view, setView] = useState<ChatConnectionView>({ status: 'connecting' });

  const handlersRef = useRef(handlers);
  const epochRef = useRef(epoch);
  const openRef = useRef<{ connection: ChatConnection; epoch: number; end: { ended: boolean } } | null>(null);

  // 아래 Effect보다 먼저 선언해 같은 렌더의 연결이 새 세대를 기록하게 한다.
  useEffect(() => {
    handlersRef.current = handlers;
    epochRef.current = epoch;
  });

  useEffect(() => {
    if (member === null) return undefined;
    const end = { ended: false };
    const connection = openChatConnection({
      client,
      broadcastId,
      onEvent: (event) => handlersRef.current.onEvent(event),
      ...(member ? { onSendError: (error: ChatSendError) => handlersRef.current.onSendError(error) } : {}),
      onStateChange: (state) => {
        if (state.status === 'ended') end.ended = true;
        setView(state);
      },
    });
    const opened = { connection, epoch: epochRef.current, end };
    openRef.current = opened;
    return () => {
      connection.close();
      if (openRef.current === opened) openRef.current = null;
    };
  }, [client, broadcastId, member]);

  useEffect(() => {
    const opened = openRef.current;
    if (opened === null || opened.epoch === epoch) return;
    opened.connection.close();
    openRef.current = null;
    // 이미 끝난 연결(ERROR·끊김·토큰 실패)은 그 사유를 그대로 둔다(FE-D143: 끝난 이유를 상태로 알림)
    if (!opened.end.ended) setView({ status: 'ended', cause: 'auth-changed' });
  }, [epoch]);

  const send = useCallback((content: string, clientMessageId: string) => openRef.current?.connection.send(content, clientMessageId) ?? false, []);

  return { view, member, send };
}
