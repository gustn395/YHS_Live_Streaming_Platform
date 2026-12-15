import { ActivationState, Client, type IFrame, type StompSubscription } from '@stomp/stompjs';
import type { ApiClient } from '../../shared/api/apiClient';
import { CSRF_HEADER_NAME } from '../../shared/api/csrfToken';
import { parseSendError, type ChatSendError } from './chatSend';
import { parseTopicEvent, type ChatTopicEvent } from './chatTopic';

/** 연결 경로(CH-D015 (1)). 개발·preview 서버는 Vite가 이 경로만 Backend로 넘긴다(FE-D145). */
const ENDPOINT_PATH = '/ws/chat';

/** 정상 종료(DISCONNECT → RECEIPT → close)를 기다리는 한도. 넘으면 라이브러리의 강제 종료로 WebSocket을 버린다(FE-D142). */
export const CHAT_CLOSE_TIMEOUT_MS = 3_000;

/**
 * 연결 상태. `connected`는 CONNECTED를 받고 SUBSCRIBE를 보낸 상태다(구독 성공 확인 응답은 계약에 없다).
 * `ended`는 끝난 상태이고 다시 연결하지 않는다(FE-D143): 토큰 획득 실패, 서버 ERROR 프레임(code, stomp-protocol 4장),
 * 예상하지 못한 끊김. 호출한 쪽이 닫은 뒤에는 상태를 알리지 않는다.
 */
export type ChatConnectionState =
  | { status: 'connecting' }
  | { status: 'connected' }
  | { status: 'ended'; cause: 'csrf-unavailable' | 'connection-lost' }
  | { status: 'ended'; cause: 'server-error'; code: string | null };

export interface ChatConnectionOptions {
  client: ApiClient;
  broadcastId: number;
  onEvent: (event: ChatTopicEvent) => void;
  onStateChange: (state: ChatConnectionState) => void;
  /**
   * 주면 로그인 연결로 쓴다: 개인 오류 큐를 구독하고 `send`를 허용한다(FE-D159 (3)). 인증을 확인한 회원일 때만 준다. 비로그인 연결의 이
   * 구독은 서버가 거부하고 연결을 끊는다(CH-D022 (5)).
   */
  onSendError?: (error: ChatSendError) => void;
}

export interface ChatConnection {
  /**
   * 메시지를 보낸다. 로그인 연결이 connected일 때만 보내고 보냈는지를 돌려준다. 보낸 것이 저장된 것은 아니다(CH-D024).
   * 개인 오류 큐 구독은 먼저 요청하지만 서버 등록이 끝났는지는 알 수 없다(FE-D159 (5)).
   */
  send(content: string, clientMessageId: string): boolean;
  /** 정리한다. 여러 번 불러도 한 번만 정리하고, 그 뒤 콜백은 부르지 않는다(FE-D142 (4)). */
  close(): void;
}

function endpointUrl(): string {
  const url = new URL(ENDPOINT_PATH, window.location.href);
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
  return url.toString();
}

/**
 * 방송 하나의 채팅 연결을 연다(FE-D142). 순서: 공통 Client로 CSRF 토큰 획득(FE-D140, 실패하면 WebSocket을 만들지 않음) →
 * `/ws/chat` 핸드셰이크 → CONNECT(`X-XSRF-TOKEN`) → 로그인 연결이면 `/user/queue/errors`, 이어서 `/topic/chat/{broadcastId}` 구독. 자동 재연결과 heartbeat는 끈다(FE-D143).
 */
export function openChatConnection({ client, broadcastId, onEvent, onStateChange, onSendError }: ChatConnectionOptions): ChatConnection {
  const abort = new AbortController();
  let closed = false;
  let ended = false;
  let stomp: Client | null = null;
  let subscriptions: StompSubscription[] = [];

  const report = (state: ChatConnectionState) => {
    if (closed || ended) return;
    if (state.status === 'ended') ended = true;
    onStateChange(state);
  };

  /** 서버 쪽 사유로 끝났다. 라이브러리를 비활성으로 돌려 남은 소켓을 정리한다. */
  const end = (state: ChatConnectionState) => {
    report(state);
    void stomp?.deactivate();
  };

  function start(token: string) {
    stomp = new Client({
      brokerURL: endpointUrl(),
      connectHeaders: { [CSRF_HEADER_NAME]: token },
      reconnectDelay: 0,
      heartbeatIncoming: 0,
      heartbeatOutgoing: 0,
      debug: () => {},
      onConnect: () => {
        if (closed || ended || stomp === null) return;
        if (onSendError !== undefined) {
          subscriptions.push(
            stomp.subscribe('/user/queue/errors', (frame) => {
              if (closed || ended) return;
              const error = parseSendError(frame.body);
              if (error !== null) onSendError(error);
            }),
          );
        }
        subscriptions.push(
          stomp.subscribe(`/topic/chat/${broadcastId}`, (frame) => {
            if (closed || ended) return;
            const event = parseTopicEvent(frame.body, broadcastId);
            if (event !== null) onEvent(event);
          }),
        );
        report({ status: 'connected' });
      },
      onStompError: (frame: IFrame) => {
        end({ status: 'ended', cause: 'server-error', code: frame.headers.message ?? null });
      },
      onWebSocketClose: () => {
        end({ status: 'ended', cause: 'connection-lost' });
      },
    });
    stomp.activate();
  }

  report({ status: 'connecting' });
  client.obtainCsrfToken(abort.signal).then(
    (token) => {
      if (!closed) start(token);
    },
    () => report({ status: 'ended', cause: 'csrf-unavailable' }),
  );

  return {
    send(content, clientMessageId) {
      if (onSendError === undefined || closed || ended || subscriptions.length === 0 || stomp?.connected !== true) return false;
      stomp.publish({
        destination: `/app/chat/${broadcastId}/send`,
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ clientMessageId, content }),
      });
      return true;
    },
    close() {
      if (closed) return;
      closed = true;
      abort.abort();
      const current = stomp;
      if (current === null) return;
      if (current.connected) for (const subscription of subscriptions) subscription.unsubscribe();
      subscriptions = [];
      void current.deactivate();
      // 정상 종료가 끝나지 않아도 WebSocket을 남기지 않는다(라이브러리의 강제 종료).
      setTimeout(() => {
        if (current.state !== ActivationState.INACTIVE) void current.deactivate({ force: true });
      }, CHAT_CLOSE_TIMEOUT_MS);
    },
  };
}
