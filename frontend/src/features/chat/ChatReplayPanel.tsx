import { memo, useEffect, useImperativeHandle, useLayoutEffect, useRef, useState, type Ref } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { waitUntil } from '../../shared/time/deadline';
import { fetchChatHistory } from './chatApi';
import { ChatMessageBody } from './ChatMessageBody';
import styles from './ChatPanel.module.css';
import { startChatReplay, type ChatReplay, type ChatReplayAxis, type ChatReplayLine, type ChatReplayView } from './chatReplay';
import { anchoredScrollTop, isAtBottom, readAnchor, type ScrollAnchor } from './chatScroll';
import { CHAT_REPLAY_TEXT as T, CHAT_TEXT } from './chatText';

/** 채팅 보관기간. 서버 설정(CH-D013의 30일)과 같게 두는 화면의 유일한 값이다. 서버 설정을 바꾸면 함께 고친다(FE-D256 (6)·(7)). */
const CHAT_RETENTION_DAYS = 30;

export interface ChatReplayHandle {
  /** 영상의 재생 위치(초)와 배속. seek는 사용자가 탐색했다는 뜻이다. */
  follow: (playhead: { seconds: number; rate: number; seek: boolean }) => void;
}

export interface ChatReplayPanelProps {
  ref?: Ref<ChatReplayHandle>;
  client: ApiClient;
  broadcastId: number;
  /** 방송 시작 시각(ms). 만료 가능성 안내에 쓴다. */
  broadcastStartedAt: number;
  /** 영상 위치와 실제 시각의 변환. 렌더마다 새로 만들지 않는다. null이면 맞출 수 없어 조회하지 않는다. */
  axis: ChatReplayAxis | null;
  /** 영상 위치(ms)의 표시. */
  formatPosition: (positionMs: number) => string;
}

const INITIAL: ChatReplayView = { messages: [], phase: 'loading', retryAt: null, empty: 'later' };
const EMPTY_TEXT = { later: T.emptyLater, rest: T.emptyRest, none: T.emptyNone };

const ReplayLine = memo(function ReplayLine({ line: { message, positionMs }, formatPosition }: { line: ChatReplayLine; formatPosition: (positionMs: number) => string }) {
  return (
    <li className={message.messageType === 'DONATION' ? `${styles.message} ${styles.donation}` : styles.message} data-message-id={message.messageId}>
      <ChatMessageBody message={message} />
      <span className={styles.time}>{formatPosition(positionMs)}</span>
    </li>
  );
});

/**
 * 다시보기의 채팅(FE-D253). 영상은 모르고, 화면이 follow로 알려 주는 위치를 따라간다. 조회·보관·재시도는 chatReplay가 맡는다.
 * 맨 아래를 볼 때만 새 채팅을 따라가고, 위를 볼 때는 보이던 첫 줄의 위치를 지킨다. 다른 다시보기로 바뀌면 화면이 key로 새로 마운트한다.
 */
export function ChatReplayPanel({ ref, client, broadcastId, broadcastStartedAt, axis, formatPosition }: ChatReplayPanelProps) {
  const [view, setView] = useState(INITIAL);
  const [mayBeExpired] = useState(() => Date.now() - broadcastStartedAt >= CHAT_RETENTION_DAYS * 86_400_000);
  const replayRef = useRef<ChatReplay | null>(null);
  const logRef = useRef<HTMLDivElement>(null);
  const followingRef = useRef(true);
  const anchorRef = useRef<ScrollAnchor | null>(null);

  useEffect(() => {
    if (axis === null) return;
    const replay = startChatReplay({ axis, fetchPage: (query, signal) => fetchChatHistory(client, broadcastId, query, signal), onChange: setView });
    replayRef.current = replay;
    return () => replay.dispose();
  }, [client, broadcastId, axis]);

  useImperativeHandle(
    ref,
    () => ({
      follow({ seconds, rate, seek }) {
        const positionMs = Math.round(seconds * 1000);
        if (!seek) return replayRef.current?.move(positionMs, rate);
        // 탐색하면 목록이 새로 시작하므로 읽던 자리가 없다
        followingRef.current = true;
        replayRef.current?.seek(positionMs, rate);
      },
    }),
    [],
  );

  const { messages, phase, retryAt, empty } = view;
  useLayoutEffect(() => {
    const el = logRef.current;
    if (el === null) return;
    if (followingRef.current) {
      el.scrollTop = el.scrollHeight;
      return;
    }
    const anchor = anchorRef.current;
    if (anchor === null) return;
    // 보던 줄까지 제거됐으면 남은 첫 줄이 가장 가깝다
    el.scrollTop = anchoredScrollTop(el, anchor) ?? 0;
  }, [messages]);

  const onScroll = () => {
    const el = logRef.current;
    if (el === null) return;
    followingRef.current = isAtBottom(el);
    if (!followingRef.current) anchorRef.current = readAnchor(el);
  };

  const notice = axis === null ? T.unsynced : phase === 'gone' ? T.gone : phase === 'failed' ? T.failed : '';
  return (
    <section className={styles.panel} aria-label={T.title}>
      <h2 className={styles.title}>{T.title}</h2>
      {mayBeExpired && <p className={styles.notice}>{T.mayBeExpired(CHAT_RETENTION_DAYS)}</p>}
      <div ref={logRef} className={styles.log} role="log" aria-live="off" aria-label={CHAT_TEXT.log} tabIndex={0} onScroll={onScroll}>
        {axis !== null && messages.length === 0 && phase === 'loading' && <p className={styles.placeholder}>{CHAT_TEXT.loading}</p>}
        {axis !== null && messages.length === 0 && phase === 'ready' && <p className={styles.placeholder}>{EMPTY_TEXT[empty]}</p>}
        <ol className={styles.list}>
          {messages.map((line) => (
            <ReplayLine key={line.message.messageId} line={line} formatPosition={formatPosition} />
          ))}
        </ol>
      </div>
      <p role="status" className={styles.notice}>
        {notice}
      </p>
      {phase === 'failed' && (
        <RetryButton
          key={retryAt}
          retryAt={retryAt}
          onRetry={() => {
            // 누른 버튼이 사라지므로 포커스를 목록에 남긴다
            logRef.current?.focus({ preventScroll: true });
            replayRef.current?.retry();
          }}
        />
      )}
    </section>
  );
}

/** 서버가 요청한 대기 시간이 지나야 누를 수 있다(FE-D256 (2)). */
function RetryButton({ retryAt, onRetry }: { retryAt: number | null; onRetry: () => void }) {
  const [waiting, setWaiting] = useState(retryAt !== null);
  useEffect(() => (retryAt === null ? undefined : waitUntil(retryAt, () => setWaiting(false))), [retryAt]);
  return (
    <button type="button" className={styles.button} aria-disabled={waiting} onClick={() => !waiting && onRetry()}>
      {T.retry}
    </button>
  );
}
