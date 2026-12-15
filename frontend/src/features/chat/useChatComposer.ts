import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchChatHistory, type ChatMessage } from './chatApi';
import { CHAT_CONTENT_MAX, contentLength, findSentMessage, isSentMessage, stripContent, type ChatSendError, type SendAttempt } from './chatSend';
import { CHAT_TEXT, SEND_ERROR_TEXT } from './chatText';

/** 전송 결과를 기다리는 한도. 넘으면 최신 기록을 한 번 조회한다(FE-D155 (4)). */
export const SEND_RESULT_WAIT_MS = 5_000;

const CHAT_MESSAGE_ID_CONFLICT = 'CHAT_MESSAGE_ID_CONFLICT';

export interface ChatSendListener {
  /** 실시간으로 받은 메시지. 삭제 ID로 거르기 전이다. */
  onMessage: (message: ChatMessage) => void;
  onSendError: (error: ChatSendError) => void;
}

/** 입력 영역이 쓰는 채팅 연결과 목록(useChatLog가 준다). */
export interface ChatSendChannel {
  send: (content: string, clientMessageId: string) => boolean;
  listen: (listener: ChatSendListener) => () => void;
  /** 지금까지 알게 된 가장 큰 messageId(ChatLog.maxSeen). */
  maxSeen: number | null;
  /** 결과 확인 조회에서 찾은 메시지를 목록에 더한다. */
  addConfirmed: (message: ChatMessage) => void;
}

/**
 * 보낸 요청 한 번. 다시 보내면 새로 만들고 attempt만 이어 쓴다. 타이머·조회 응답은 이 객체가 아직 현재 요청일 때만 반영한다(FE-D155 (6)).
 */
interface Flight {
  attempt: SendAttempt;
  /** 공백을 포함한 입력 그대로. */
  raw: string;
  /** waiting: 결과를 기다림, unknown: 확인하지 못함, rejected: 서버가 거부했거나 보내지 못함. */
  phase: 'waiting' | 'unknown' | 'rejected';
  /** 같은 ID의 앞선 전송이 저장됐는지 확인하지 못했다. 개인 오류가 와도 저장되지 않았다고 볼 수 없다(FE-D155 (6)). */
  readonly unsure: boolean;
  /** 저장 여부를 확정하지 못한 채 받은 개인 오류의 안내. 결과를 확인하지 못하면 함께 보인다. */
  errorText?: string;
  timer?: ReturnType<typeof setTimeout>;
  readonly abort: AbortController;
}

export interface ChatComposerState {
  text: string;
  setText: (text: string) => void;
  /** 정규화한 본문의 코드 포인트 수. */
  length: number;
  tooLong: boolean;
  sending: boolean;
  /** 결과를 모르거나 거부된 내용을 고치지 않았다. 보내면 같은 clientMessageId를 쓴다. */
  resend: boolean;
  /** 보낼 수 있는 내용이고 결과를 기다리는 전송이 없다. */
  sendable: boolean;
  submit: () => void;
  notice: string;
  /** 복원할 내용이 있고 입력창이 비어 있으면 그 동작이다(FE-D156 (2)). */
  restore: (() => void) | null;
}

/**
 * 메시지 작성과 결과 판정(FE-D155·FE-D156). 방송·회원·인증 세대가 바뀌면 화면이 key로 새로 마운트해, 입력 내용·복구 데이터·진행 중인
 * 확인을 모두 버린다(FE-D156 (3)).
 */
export function useChatComposer(client: ApiClient, broadcastId: number, senderId: number, channel: ChatSendChannel): ChatComposerState {
  const [text, setTextState] = useState('');
  const [phase, setPhase] = useState<Flight['phase'] | 'idle'>('idle');
  const [sentContent, setSentContent] = useState('');
  const [notice, setNotice] = useState('');
  const [restorable, setRestorable] = useState<string | null>(null);
  const textRef = useRef('');
  const flightRef = useRef<Flight | null>(null);
  const { send, listen, maxSeen, addConfirmed } = channel;

  const setText = useCallback((next: string) => {
    textRef.current = next;
    setTextState(next);
  }, []);

  const stop = useCallback(() => {
    clearTimeout(flightRef.current?.timer);
    flightRef.current?.abort.abort();
  }, []);

  const settle = useCallback(
    (flight: Flight, next: 'unknown' | 'rejected', message: string) => {
      stop();
      flight.phase = next;
      setPhase(next);
      setNotice(message);
    },
    [stop],
  );

  /** 성공으로 추정한다. 보낸 내용은 항상 보관하고(FE-D156 (1)), 그 사이 고친 내용은 지우지 않는다. */
  const succeed = useCallback(
    (flight: Flight) => {
      stop();
      flightRef.current = null;
      setPhase('idle');
      setNotice('');
      setRestorable(flight.raw);
      if (stripContent(textRef.current) === flight.attempt.content) setText('');
    },
    [stop, setText],
  );

  useEffect(
    () =>
      listen({
        onMessage: (message) => {
          const flight = flightRef.current;
          // 거부된 뒤에도 본다: 같은 ID로 다시 보내면 첫 요청의 늦은 오류와 재시도의 오류를 구분할 수 없고, 어느 쪽이든 저장됐을 수 있다
          if (flight !== null && isSentMessage(message, flight.attempt)) succeed(flight);
        },
        onSendError: ({ code, clientMessageId }) => {
          const flight = flightRef.current;
          if (flight === null || flight.phase === 'rejected') return;
          const progress = flight.phase === 'waiting' ? CHAT_TEXT.checkingResult : CHAT_TEXT.unknownResult;
          if (clientMessageId === null) {
            // 어느 전송의 오류인지 알 수 없다. 안내만 하고 결과 확인을 계속한다
            setNotice(`${CHAT_TEXT.unmatchedError} ${progress}`);
            return;
          }
          if (clientMessageId !== flight.attempt.clientMessageId) return;
          const errorText = SEND_ERROR_TEXT[code] ?? CHAT_TEXT.sendFailed;
          // ID 충돌은 그 ID로 다른 내용이 저장됐다는 뜻이라 미확정이어도 확정한다
          if (flight.unsure && code !== CHAT_MESSAGE_ID_CONFLICT) {
            flight.errorText = errorText;
            setNotice(`${errorText} ${progress}`);
            return;
          }
          settle(flight, 'rejected', errorText);
          if (code === CHAT_MESSAGE_ID_CONFLICT) {
            // 같은 ID로는 계속 거부된다. 사용자가 다시 보낼 때 새 ID를 만든다
            flightRef.current = null;
            setPhase('idle');
          }
        },
      }),
    [listen, succeed, settle],
  );

  useEffect(
    () => () => {
      stop();
      flightRef.current = null;
    },
    [stop],
  );

  const confirm = (flight: Flight) => {
    const giveUp = () => settle(flight, 'unknown', [flight.errorText, CHAT_TEXT.unknownResult].filter(Boolean).join(' '));
    fetchChatHistory(client, broadcastId, {}, flight.abort.signal).then(
      (page) => {
        if (flightRef.current !== flight || flight.phase !== 'waiting') return;
        const found = findSentMessage(page, flight.attempt);
        if (found === null) {
          giveUp();
          return;
        }
        addConfirmed(found);
        succeed(flight);
      },
      () => {
        if (flightRef.current === flight && flight.phase === 'waiting') giveUp();
      },
    );
  };

  const content = stripContent(text);
  const length = contentLength(content);
  const tooLong = length > CHAT_CONTENT_MAX;
  const sending = phase === 'waiting';
  const sendable = length > 0 && !tooLong && !sending;

  const submit = () => {
    const previous = flightRef.current;
    if (!sendable || previous?.phase === 'waiting') return;
    stop();
    const same = previous?.attempt.content === content ? previous : null;
    const attempt = same?.attempt ?? { clientMessageId: crypto.randomUUID(), content, senderId, baseline: maxSeen };
    const unsure = same !== null && (same.unsure || same.phase === 'unknown');
    const flight: Flight = { attempt, raw: text, phase: 'waiting', unsure, abort: new AbortController() };
    flightRef.current = flight;
    setRestorable(null);
    setSentContent(content);
    if (!send(content, attempt.clientMessageId)) {
      settle(flight, 'rejected', CHAT_TEXT.notSent);
      return;
    }
    flight.timer = setTimeout(() => confirm(flight), SEND_RESULT_WAIT_MS);
    setPhase('waiting');
    setNotice('');
  };

  return {
    text,
    setText,
    length,
    tooLong,
    sending,
    resend: (phase === 'unknown' || phase === 'rejected') && content === sentContent,
    sendable,
    submit,
    notice,
    restore: restorable !== null && text === '' ? () => setText(restorable) : null,
  };
}
