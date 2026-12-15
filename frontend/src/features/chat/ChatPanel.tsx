import { memo, useLayoutEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { BROADCAST_TIME_FORMAT } from '../broadcast/broadcastDisplay';
import type { ChatMessage } from './chatApi';
import styles from './ChatPanel.module.css';
import { CHAT_TEXT } from './chatText';
import { useChatLog } from './useChatLog';

/** 맨 아래로 보는 여유(px). 소수 배율에서 scrollTop이 끝값에 조금 못 미치는 것도 맨 아래다. */
const BOTTOM_SLACK_PX = 24;

/** 본문과 닉네임은 사용자가 쓴 값이다. React 텍스트로만 넣어 HTML로 해석하지 않는다(CHAT-19). */
const ChatLine = memo(function ChatLine({ message }: { message: ChatMessage }) {
  return (
    <li className={styles.message} data-message-id={message.messageId}>
      <span className={styles.nickname}>{message.senderNickname}</span>
      <span data-part="content">{message.content}</span>
      <time className={styles.time} dateTime={message.createdAt}>
        {BROADCAST_TIME_FORMAT.format(new Date(message.createdAt))}
      </time>
    </li>
  );
});

/**
 * 방송 상세의 읽기 전용 채팅 패널(FE-D147~FE-D152). 방송이 바뀌면 화면이 key로 새로 마운트해 쓴다.
 * 맨 아래를 볼 때만 새 메시지를 따라가고 보관 제한을 적용한다. 위를 볼 때는 화면에 보이던 첫 메시지의 위치를 유지한다.
 */
export function ChatPanel({ client, broadcastId }: { client: ApiClient; broadcastId: number }) {
  const { log, connection, latest, older, retryLatest, loadOlder, trim } = useChatLog(client, broadcastId);
  const { messages } = log;
  const newest = messages.at(-1)?.messageId ?? 0;
  const hasOlder = log.cursor !== null;

  const logRef = useRef<HTMLDivElement>(null);
  /** 위를 볼 때 화면에 보이는 첫 메시지와, 상자 위 끝에서 그 메시지까지의 거리. */
  const anchorRef = useRef<{ id: string; offset: number } | null>(null);
  /** 패널 안에서 마지막으로 포커스를 받은 요소. */
  const focusedRef = useRef<HTMLElement | null>(null);
  const [following, setFollowing] = useState(true);
  /** 맨 아래를 떠날 때까지 본 범위. 그 뒤 실시간 메시지나 더 새로운 기록이 오면 "새 메시지" 버튼을 보인다. */
  const [seen, setSeen] = useState({ newest: 0, liveCount: 0 });

  useLayoutEffect(() => {
    const el = logRef.current;
    if (el === null) return;
    if (following) {
      el.scrollTop = el.scrollHeight;
      trim();
      return;
    }
    const anchor = anchorRef.current;
    const line = anchor === null ? null : el.querySelector<HTMLElement>(`[data-message-id="${anchor.id}"]`);
    if (anchor !== null && line !== null) el.scrollTop = line.offsetTop - anchor.offset;
  }, [messages, following, trim]);

  // 포커스가 있던 버튼이 사라지면 포커스를 목록에 남긴다. 다른 곳으로 옮긴 포커스는 건드리지 않는다
  useLayoutEffect(() => {
    if (focusedRef.current === null || focusedRef.current.isConnected) return;
    focusedRef.current = null;
    if (document.activeElement === document.body) logRef.current?.focus({ preventScroll: true });
  });

  const onScroll = () => {
    const el = logRef.current;
    if (el === null) return;
    const atBottom = el.scrollHeight - el.scrollTop - el.clientHeight <= BOTTOM_SLACK_PX;
    if (!atBottom) {
      const line = [...el.querySelectorAll<HTMLElement>('[data-message-id]')].find((li) => li.offsetTop + li.offsetHeight > el.scrollTop);
      anchorRef.current = line === undefined ? null : { id: line.dataset.messageId!, offset: line.offsetTop - el.scrollTop };
      if (following) setSeen({ newest, liveCount: log.liveCount });
    }
    setFollowing(atBottom);
  };

  const pressOlder = () => {
    if (older === 'loading') return;
    // 맨 아래에 머물면 불러온 기록이 바로 제거 대상이 된다. 맨 위로 옮겨 과거 보기로 바꾼다(FE-D149 (4))
    if (following && logRef.current !== null) {
      logRef.current.scrollTop = 0;
      onScroll();
    }
    loadOlder();
  };
  const pressNew = () => {
    logRef.current?.focus({ preventScroll: true });
    setFollowing(true);
  };
  const pressRetry = () => {
    logRef.current?.focus({ preventScroll: true });
    retryLatest();
  };

  // 둘 다 실패할 수 있다. 하나가 다른 하나를 가리면 나중 실패를 읽어 주지 않는다
  const historyNotice = [latest === 'failed' && CHAT_TEXT.latestFailed, older === 'failed' && CHAT_TEXT.olderFailed].filter(Boolean).join(' ');
  const hasNew = !following && (newest > seen.newest || log.liveCount > seen.liveCount);
  return (
    <section
      className={styles.panel}
      aria-label={CHAT_TEXT.title}
      onFocus={(event) => {
        focusedRef.current = event.target;
      }}
    >
      <div className={styles.header}>
        <h2 className={styles.title}>{CHAT_TEXT.title}</h2>
        {hasOlder && (
          <button type="button" className={styles.button} aria-disabled={older === 'loading'} onClick={pressOlder}>
            {older === 'failed' ? CHAT_TEXT.olderRetry : CHAT_TEXT.older}
          </button>
        )}
      </div>
      {/* 새 메시지는 자동으로 읽지 않는다(FE-D152 (2)). 키보드로 스크롤할 수 있게 포커스를 받는다 */}
      <div ref={logRef} className={styles.log} role="log" aria-live="off" aria-label={CHAT_TEXT.log} tabIndex={0} onScroll={onScroll}>
        {messages.length === 0 && latest !== 'failed' && (
          <p className={styles.placeholder}>{latest === 'loading' ? CHAT_TEXT.loading : CHAT_TEXT.empty}</p>
        )}
        <ol className={styles.list}>
          {messages.map((message) => (
            <ChatLine key={message.messageId} message={message} />
          ))}
        </ol>
      </div>
      {hasNew && (
        <button type="button" className={styles.button} onClick={pressNew}>
          {CHAT_TEXT.newMessages}
        </button>
      )}
      {/* live region은 미리 두고 문구만 바꾼다. 연결 종료와 조회 실패를 따로 안내한다(FE-D151) */}
      <p role="status" className={styles.notice}>
        {connection.status === 'ended' ? CHAT_TEXT.disconnected : ''}
      </p>
      <p role="status" className={styles.notice}>
        {historyNotice}
      </p>
      {latest === 'failed' && (
        <button type="button" className={styles.button} onClick={pressRetry}>
          {CHAT_TEXT.retry}
        </button>
      )}
    </section>
  );
}
