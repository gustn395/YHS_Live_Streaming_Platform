import { memo, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { principalMemberId, useAuth } from '../auth';
import { BROADCAST_TIME_FORMAT, type BroadcastStatus } from '../broadcast';
import type { ChatMessage } from './chatApi';
import { ChatInputArea } from './ChatComposer';
import { ChatConnectionCount } from './ChatConnectionCount';
import styles from './ChatPanel.module.css';
import { CHAT_TEXT } from './chatText';
import type { ChatConnectionView } from './useChatConnection';
import { useChatDelete, type ChatDelete } from './useChatDelete';
import { useChatLog } from './useChatLog';

/** 맨 아래로 보는 여유(px). 소수 배율에서 scrollTop이 끝값에 조금 못 미치는 것도 맨 아래다. */
const BOTTOM_SLACK_PX = 24;

interface ChatLineProps {
  message: ChatMessage;
  /** 삭제 조작의 상태. none이면 삭제할 수 없는 메시지다. */
  deletion: 'none' | 'available' | 'confirming' | 'deleting';
  actions: Pick<ChatDelete, 'ask' | 'cancel' | 'confirm'>;
}

/** 후원 메시지의 내용(FE-D231). 닉네임과 메시지의 글 방향이 옆의 금액 자리를 바꾸지 않게 bdi로 격리한다. */
function DonationBody({ message }: { message: ChatMessage }) {
  return (
    <>
      <span className={styles.donationLabel}>{CHAT_TEXT.donation}</span> <bdi className={styles.donor}>{message.senderNickname}</bdi>{' '}
      <span className={styles.amount} data-part="amount">
        {CHAT_TEXT.donationAmount(message.donationAmount!)}
      </span>{' '}
      {message.content !== null && <bdi data-part="content">{message.content}</bdi>}{' '}
    </>
  );
}

/** 본문과 닉네임은 사용자가 쓴 값이다. React 텍스트로만 넣어 HTML로 해석하지 않는다(CHAT-19). */
const ChatLine = memo(function ChatLine({ message, deletion, actions }: ChatLineProps) {
  const deleteRef = useRef<HTMLButtonElement>(null);
  const cancelRef = useRef<HTMLButtonElement>(null);
  const previousRef = useRef(deletion);
  /** 취소·삭제를 눌러 확인을 닫는 중이다. 누른 버튼이 사라지므로 포커스를 삭제 버튼으로 돌려준다. */
  const closingRef = useRef(false);

  // 버튼이 바뀌는 동안 키보드 위치를 지킨다: 확인을 열면 안전한 쪽(취소)으로, 눌러서 닫으면 삭제 버튼으로 간다
  useLayoutEffect(() => {
    const previous = previousRef.current;
    previousRef.current = deletion;
    if (previous === deletion) return;
    const closing = closingRef.current;
    closingRef.current = false;
    if (deletion === 'confirming') cancelRef.current?.focus({ preventScroll: true });
    else if (closing && document.activeElement === document.body) deleteRef.current?.focus({ preventScroll: true });
  }, [deletion]);

  const close = (action: () => void) => {
    closingRef.current = true;
    action();
  };

  const donation = message.messageType === 'DONATION';
  const deleteLabel = donation ? CHAT_TEXT.donationDeleteLabel : CHAT_TEXT.deleteLabel;
  const deleteConfirm = donation ? CHAT_TEXT.donationDeleteConfirm : CHAT_TEXT.deleteConfirm;
  return (
    <li className={donation ? `${styles.message} ${styles.donation}` : styles.message} data-message-id={message.messageId}>
      {donation ? (
        <DonationBody message={message} />
      ) : (
        <>
          <span className={styles.nickname}>{message.senderNickname}</span>
          <span data-part="content">{message.content}</span>
        </>
      )}
      <time className={styles.time} dateTime={message.createdAt}>
        {BROADCAST_TIME_FORMAT.format(new Date(message.createdAt))}
      </time>
      {(deletion === 'available' || deletion === 'deleting') && (
        <button
          ref={deleteRef}
          type="button"
          className={styles.lineButton}
          aria-label={deletion === 'deleting' ? CHAT_TEXT.deleting : deleteLabel(message.senderNickname)}
          aria-disabled={deletion === 'deleting'}
          onClick={() => deletion === 'available' && actions.ask(message.messageId)}
        >
          {deletion === 'deleting' ? CHAT_TEXT.deleting : CHAT_TEXT.delete}
        </button>
      )}
      {deletion === 'confirming' && (
        <span role="group" aria-label={deleteConfirm} className={styles.confirm}>
          <span>{deleteConfirm}</span>
          <button ref={cancelRef} type="button" className={styles.lineButton} onClick={() => close(actions.cancel)}>
            {CHAT_TEXT.deleteCancel}
          </button>
          <button type="button" className={styles.lineButton} onClick={() => close(() => actions.confirm(message.messageId))}>
            {CHAT_TEXT.delete}
          </button>
        </span>
      )}
    </li>
  );
});

/** 연결 안내. 멈춘 원인은 stopped 상태에만 있어, 다시 시도하거나 연결되면 더한 문구도 함께 사라진다(FE-D173 (4)). */
function connectionNotice(connection: ChatConnectionView): string {
  if (connection.status === 'reconnecting') return CHAT_TEXT.reconnecting;
  if (connection.status !== 'stopped') return '';
  return connection.connectFailed ? `${CHAT_TEXT.stopped} ${CHAT_TEXT.connectFailed}` : CHAT_TEXT.stopped;
}

export interface ChatPanelProps {
  client: ApiClient;
  broadcastId: number;
  /** 방송 소유자. 소유자는 후원 메시지를 포함한 모든 메시지의 삭제 버튼을 본다(FE-D160 (1), FE-D232). */
  ownerId: number;
  /** 방송 상세 조회의 상태(FE-D158 (3)). */
  status: BroadcastStatus;
  /** 로그인 뒤 이 화면으로 돌아오는 로그인 주소. */
  loginHref: string;
  /** 방송 상태를 다시 조회할 때다(FE-D162). 상태 관리는 방송 상세가 한다. */
  onStatusSignal: () => void;
  /** 방송이 삭제됐다. 화면이 이 패널을 내린다(FE-D163 (3)). */
  onBroadcastDeleted: () => void;
}

/**
 * 방송 상세의 채팅 패널(FE-D147~FE-D152, 작성·삭제 FE-D155~FE-D160, 다시 연결 FE-D162~FE-D167·FE-D173, 접속자 수 FE-D170). MemberProfileProvider 안에서 쓴다. 방송이 바뀌면 화면이 key로 새로 마운트해 쓴다.
 * 맨 아래를 볼 때만 새 메시지를 따라가고 보관 제한을 적용한다. 위를 볼 때는 화면에 보이던 첫 메시지의 위치를 유지한다.
 */
export function ChatPanel({ client, broadcastId, ownerId, status, loginHref, onStatusSignal, onBroadcastDeleted }: ChatPanelProps) {
  const { log, connection, synced, canReconnect, reconnect, channel, remove, latest, older, retryLatest, loadOlder, trim } = useChatLog(client, broadcastId, {
    ended: status === 'ENDED',
    onStatusSignal,
    onBroadcastDeleted,
  });
  const { state: auth } = useAuth();
  const memberId = auth.status === 'authenticated' ? principalMemberId(auth.principal) : null;
  const { confirming, deleting, failure, ask, cancel, confirm } = useChatDelete(client, broadcastId, `${auth.epoch}:${memberId}`, remove);
  const actions = useMemo(() => ({ ask, cancel, confirm }), [ask, cancel, confirm]);
  // 후원 메시지는 senderId가 null이라 후원자 본인도 버튼을 보지 못하고 방송 소유자만 본다(FE-D232)
  const deletionOf = ({ messageId, senderId }: ChatMessage): ChatLineProps['deletion'] => {
    if (memberId === null || (memberId !== senderId && memberId !== ownerId)) return 'none';
    return deleting.has(messageId) ? 'deleting' : confirming === messageId ? 'confirming' : 'available';
  };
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
  const pressReconnect = () => {
    logRef.current?.focus({ preventScroll: true });
    reconnect();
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
        <div className={styles.heading}>
          <h2 className={styles.title}>{CHAT_TEXT.title}</h2>
          <ChatConnectionCount client={client} broadcastId={broadcastId} ended={status === 'ENDED'} />
        </div>
        {hasOlder && (
          <button type="button" className={styles.button} aria-disabled={older === 'loading'} onClick={pressOlder}>
            {older === 'failed' ? CHAT_TEXT.olderRetry : CHAT_TEXT.older}
          </button>
        )}
      </div>
      {/* 새 메시지는 자동으로 읽지 않는다(FE-D152 (2)). 키보드로 스크롤할 수 있게 포커스를 받는다 */}
      <div ref={logRef} className={styles.log} role="log" aria-live="off" aria-label={CHAT_TEXT.log} tabIndex={0} onScroll={onScroll}>
        {messages.length === 0 && latest !== 'failed' && (latest === 'loading' || !hasOlder) && (
          <p className={styles.placeholder}>{latest === 'loading' ? CHAT_TEXT.loading : CHAT_TEXT.empty}</p>
        )}
        <ol className={styles.list}>
          {messages.map((message) => (
            <ChatLine key={message.messageId} message={message} deletion={deletionOf(message)} actions={actions} />
          ))}
        </ol>
      </div>
      {hasNew && (
        <button type="button" className={styles.button} onClick={pressNew}>
          {CHAT_TEXT.newMessages}
        </button>
      )}
      {/* live region은 미리 두고 문구만 바꾼다. 되풀이해 읽지 않게 대기 시간과 시도 횟수는 넣지 않는다. 연결 상태와 조회 실패를 따로 안내한다(FE-D151) */}
      <p role="status" className={styles.notice}>
        {connectionNotice(connection)}
      </p>
      {canReconnect && (
        <button type="button" className={styles.button} onClick={pressReconnect}>
          {CHAT_TEXT.reconnect}
        </button>
      )}
      <p role="status" className={styles.notice}>
        {historyNotice}
      </p>
      {latest === 'failed' && (
        <button type="button" className={styles.button} onClick={pressRetry}>
          {CHAT_TEXT.retry}
        </button>
      )}
      {/* 요청이 실패했어도 삭제 알림으로 이미 사라졌으면 안내하지 않는다 */}
      <p role="status" className={styles.notice}>
        {failure !== null && !log.deletedIds.has(failure.messageId) ? failure.text : ''}
      </p>
      <ChatInputArea client={client} broadcastId={broadcastId} status={status} loginHref={loginHref} connection={connection} synced={synced} channel={channel} />
    </section>
  );
}
