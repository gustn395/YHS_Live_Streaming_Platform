import type { ChatMessage } from './chatApi';
import styles from './ChatPanel.module.css';
import { CHAT_TEXT } from './chatText';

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

/** 메시지 한 줄의 닉네임과 본문. 라이브 채팅과 Chat Replay가 함께 쓴다. 사용자가 쓴 값이므로 React 텍스트로만 넣어 HTML로 해석하지 않는다(CHAT-19). */
export function ChatMessageBody({ message }: { message: ChatMessage }) {
  if (message.messageType === 'DONATION') return <DonationBody message={message} />;
  return (
    <>
      <span className={styles.nickname}>{message.senderNickname}</span>
      <span data-part="content">{message.content}</span>
    </>
  );
}
