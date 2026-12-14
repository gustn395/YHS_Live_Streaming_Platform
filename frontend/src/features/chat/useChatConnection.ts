import { useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { useAuth } from '../auth/useAuth';
import { openChatConnection, type ChatConnection, type ChatConnectionState } from './chatConnection';
import type { ChatTopicEvent } from './chatTopic';

/** 화면이 보는 연결 상태. `auth-changed`는 인증 세대가 바뀌어 닫은 것이고 다시 열지 않는다(재연결은 CH-FE-04). */
export type ChatConnectionView = ChatConnectionState | { status: 'ended'; cause: 'auth-changed' };

/**
 * 방송 화면 하나가 소유하는 채팅 연결(FE-D142). 방송이 바뀌거나 화면을 떠나면 정리하고, 인증 세대가 바뀌면 닫는다.
 * 세대 변경은 새 연결을 만들지 않는다: 연결 Effect는 방송·Client에만 반응하고, 세대는 따로 보고 닫기만 한다.
 * 연결의 로그인 여부는 핸드셰이크 때 정해지므로(CH-D015) 인증 초기화가 끝난 뒤에 연다.
 */
export function useChatConnection(client: ApiClient, broadcastId: number, onEvent: (event: ChatTopicEvent) => void): ChatConnectionView {
  const { state: auth } = useAuth();
  const epoch = auth.epoch;
  const ready = auth.status !== 'initializing';
  const [view, setView] = useState<ChatConnectionView>({ status: 'connecting' });

  const onEventRef = useRef(onEvent);
  const epochRef = useRef(epoch);
  const openRef = useRef<{ connection: ChatConnection; epoch: number; end: { ended: boolean } } | null>(null);

  // 아래 Effect보다 먼저 선언해 같은 렌더의 연결이 새 세대를 기록하게 한다.
  useEffect(() => {
    onEventRef.current = onEvent;
    epochRef.current = epoch;
  });

  useEffect(() => {
    if (!ready) return undefined;
    const end = { ended: false };
    const connection = openChatConnection({
      client,
      broadcastId,
      onEvent: (event) => onEventRef.current(event),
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
  }, [client, broadcastId, ready]);

  useEffect(() => {
    const opened = openRef.current;
    if (opened === null || opened.epoch === epoch) return;
    opened.connection.close();
    openRef.current = null;
    // 이미 끝난 연결(ERROR·끊김·토큰 실패)은 그 사유를 그대로 둔다(FE-D143: 끝난 이유를 상태로 알림)
    if (!opened.end.ended) setView({ status: 'ended', cause: 'auth-changed' });
  }, [epoch]);

  return view;
}
