import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchChatHistory, type ChatHistoryPage, type ChatMessage } from './chatApi';
import { CHAT_CONTENT_MAX, contentLength, findSentMessage, isSentMessage, stripContent, type ChatSendError, type SendAttempt } from './chatSend';
import { CHAT_TEXT, SEND_ERROR_TEXT } from './chatText';

/** 전송 결과를 기다리는 한도. 넘으면 최신 기록을 한 번 조회한다(FE-D155 (4)). 연결이 끊기면 복구 결과로 확인한다(FE-D166). */
export const SEND_RESULT_WAIT_MS = 5_000;

const CHAT_MESSAGE_ID_CONFLICT = 'CHAT_MESSAGE_ID_CONFLICT';

export interface ChatSendListener {
  /** 실시간으로 받은 메시지. 삭제 ID로 거르기 전이다. */
  onMessage: (message: ChatMessage) => void;
  onSendError: (error: ChatSendError) => void;
  /** 연결이 끝났다. 실시간 메시지와 개인 오류를 더 받지 못한다. */
  onInterrupted: () => void;
  /** 복구·최신 기록 조회로 받은 페이지. */
  onPage: (page: ChatHistoryPage) => void;
  /** 끊긴 동안의 기록 확인이 끝났다. checked는 더 조회하지 않는 것(끝까지 확인했거나 종료된 방송의 마지막 조회를 마침), unchecked는 최신 기록을 따로 조회해야 하는 것이다(FE-D166 (3)). */
  onChecked: (result: 'checked' | 'unchecked') => void;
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
  /** 진행 중인 확인 조회. */
  abort?: AbortController;
  /** 기다리는 중에 연결이 끊겼다. 타이머와 확인 조회를 멈추고 복구가 끝나기를 기다린다(FE-D166 (2)). */
  interrupted: boolean;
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
    flightRef.current?.abort?.abort();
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

  const giveUp = useCallback(
    (flight: Flight) => settle(flight, 'unknown', [flight.errorText, CHAT_TEXT.unknownResult].filter(Boolean).join(' ')),
    [settle],
  );

  /** 최신 기록을 한 번 조회해 결과를 확인한다. 그 사이 멈추거나 바뀐 조회의 응답은 반영하지 않는다. */
  const confirm = useCallback(
    (flight: Flight) => {
      const mine = new AbortController();
      flight.abort = mine;
      const isMine = () => flightRef.current === flight && flight.phase === 'waiting' && !mine.signal.aborted;
      fetchChatHistory(client, broadcastId, {}, mine.signal).then(
        (page) => {
          if (!isMine()) return;
          const found = findSentMessage(page, flight.attempt);
          if (found === null) {
            giveUp(flight);
            return;
          }
          addConfirmed(found);
          succeed(flight);
        },
        () => {
          if (isMine()) giveUp(flight);
        },
      );
    },
    [client, broadcastId, addConfirmed, giveUp, succeed],
  );

  useEffect(
    () =>
      listen({
        onInterrupted: () => {
          const flight = flightRef.current;
          if (flight?.phase !== 'waiting') return;
          stop();
          flight.interrupted = true;
          setNotice(CHAT_TEXT.checkingResult);
        },
        // 목록에는 조회한 쪽이 이미 넣었다
        onPage: (page) => {
          const flight = flightRef.current;
          if (flight !== null && findSentMessage(page, flight.attempt) !== null) succeed(flight);
        },
        onChecked: (result) => {
          const flight = flightRef.current;
          if (flight?.phase !== 'waiting' || !flight.interrupted) return;
          flight.interrupted = false;
          if (result === 'checked') giveUp(flight);
          else confirm(flight);
        },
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
    [listen, succeed, settle, stop, giveUp, confirm],
  );

  useEffect(
    () => () => {
      stop();
      flightRef.current = null;
    },
    [stop],
  );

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
    const flight: Flight = { attempt, raw: text, phase: 'waiting', unsure, interrupted: false };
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
