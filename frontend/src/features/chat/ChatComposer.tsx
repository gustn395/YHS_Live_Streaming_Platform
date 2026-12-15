import { useId, useRef, type KeyboardEvent } from 'react';
import { Link } from 'react-router';
import type { ApiClient } from '../../shared/api/apiClient';
import { principalMemberId } from '../auth/memberAuthApi';
import { useAuth } from '../auth/useAuth';
import type { BroadcastStatus } from '../broadcast/broadcastApi';
import styles from './ChatPanel.module.css';
import { CHAT_CONTENT_MAX } from './chatSend';
import { CHAT_TEXT } from './chatText';
import { useChatComposer, type ChatSendChannel } from './useChatComposer';
import type { ChatConnectionView } from './useChatConnection';

interface ChatInputAreaProps {
  client: ApiClient;
  broadcastId: number;
  status: BroadcastStatus;
  loginHref: string;
  connection: ChatConnectionView;
  /** 로그인 연결인지(useChatConnection). */
  member: boolean | null;
  channel: ChatSendChannel;
}

/** 채팅 입력 영역(FE-D158). 비로그인은 로그인 안내만 본다. 회원·인증 세대가 바뀌면 key로 새로 시작한다(FE-D156 (3)). */
export function ChatInputArea({ loginHref, status, connection, member, ...rest }: ChatInputAreaProps) {
  const { state } = useAuth();
  if (state.status === 'initializing') {
    return <p className={styles.placeholder}>{state.initError === null ? CHAT_TEXT.checkingLogin : CHAT_TEXT.readOnly}</p>;
  }
  if (state.status === 'unauthenticated') {
    return (
      <p className={styles.placeholder}>
        <span>{CHAT_TEXT.loginRequired}</span> <Link to={loginHref}>{CHAT_TEXT.login}</Link>
      </p>
    );
  }
  const memberId = principalMemberId(state.principal);
  if (memberId === null) return <p className={styles.placeholder}>{CHAT_TEXT.readOnly}</p>;

  const allowed = status === 'LIVE' && connection.status === 'connected' && member === true;
  const reason = allowed ? '' : blockedReason(status, connection);
  return <ChatComposer key={`${state.epoch}:${memberId}`} {...rest} senderId={memberId} allowed={allowed} reason={reason} />;
}

function blockedReason(status: BroadcastStatus, connection: ChatConnectionView): string {
  if (status !== 'LIVE') return CHAT_TEXT.notLive;
  if (connection.status === 'connecting') return CHAT_TEXT.connecting;
  // 연결이 끝난 이유는 패널이 따로 안내한다(FE-D151)
  return connection.status === 'ended' ? '' : CHAT_TEXT.readOnly;
}

interface ChatComposerProps {
  client: ApiClient;
  broadcastId: number;
  channel: ChatSendChannel;
  senderId: number;
  allowed: boolean;
  /** 보낼 수 없는 이유. 보낼 수 있거나 패널이 이미 안내하면 빈 문자열. */
  reason: string;
}

function ChatComposer({ client, broadcastId, channel, senderId, allowed, reason }: ChatComposerProps) {
  const composer = useChatComposer(client, broadcastId, senderId, channel);
  const inputRef = useRef<HTMLInputElement>(null);
  const hintId = useId();
  const canSend = allowed && composer.sendable;

  const submit = () => {
    if (canSend) composer.submit();
  };
  const onKeyDown = (event: KeyboardEvent) => {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    // 조합 중인 Enter는 글자를 확정하는 입력이다. 일부 브라우저는 isComposing 대신 keyCode 229만 준다
    if (!event.nativeEvent.isComposing && event.keyCode !== 229) submit();
  };
  const restore = () => {
    composer.restore?.();
    inputRef.current?.focus();
  };

  return (
    <div className={styles.composer}>
      <div className={styles.inputRow}>
        {/* 결과를 기다리는 동안은 고치지 못하게 하되 포커스는 지킨다(disabled 대신 readOnly) */}
        <input
          ref={inputRef}
          className={styles.input}
          type="text"
          autoComplete="off"
          aria-label={CHAT_TEXT.input}
          aria-describedby={hintId}
          aria-invalid={composer.tooLong}
          value={composer.text}
          readOnly={composer.sending}
          onChange={(event) => composer.setText(event.target.value)}
          onKeyDown={onKeyDown}
        />
        <button type="button" className={styles.button} aria-disabled={!canSend} onClick={submit}>
          {composer.sending ? CHAT_TEXT.sending : composer.resend ? CHAT_TEXT.resend : CHAT_TEXT.send}
        </button>
      </div>
      <p id={hintId} className={styles.hint}>
        <span>{`${composer.length}/${CHAT_CONTENT_MAX}`}</span>
        {composer.tooLong && <span>{CHAT_TEXT.tooLong}</span>}
        {reason !== '' && <span>{reason}</span>}
      </p>
      <p role="status" className={styles.notice}>
        {composer.notice}
      </p>
      {composer.restore !== null && (
        <button type="button" className={styles.button} onClick={restore}>
          {CHAT_TEXT.restore}
        </button>
      )}
    </div>
  );
}
