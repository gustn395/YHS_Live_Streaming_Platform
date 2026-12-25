package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageType;
import java.time.Instant;

/**
 * 기록 조회 항목(원문 4.4, CH-D012 (4)). 닉네임은 조회 시점의 회원 닉네임이다(CH-D009).
 *
 * @param senderId       작성자 회원 ID. 후원 메시지는 공개하지 않아 null(CH-D077)
 * @param content        메시지 없는 후원만 null(CH-D072)
 * @param donationAmount 후원 금액(원). TEXT는 null(CH-D072)
 */
public record ChatHistoryItem(long messageId, long broadcastId, Long senderId, String senderNickname,
                              MessageType messageType, String content, Long donationAmount, Instant createdAt) {

    /**
     * 저장된 메시지와 작성자 닉네임으로 항목을 만든다. 기록 조회와 실시간 전파가 같은 필드를 쓰게 하는 유일한 생성 경로다(CH-D012 (4)).
     *
     * @throws IllegalStateException 논리 삭제된 메시지(본문을 내보내지 않는다, CH-D007 (3))
     */
    static ChatHistoryItem of(ChatMessage message, String senderNickname) {
        if (message.isDeleted()) {
            throw new IllegalStateException("deleted chat message cannot be exposed: messageId=" + message.getId());
        }
        // 비로그인도 읽는 응답이라 회원 ID로 같은 회원의 후원을 여러 방송에 걸쳐 묶지 못하게 한다. 삭제 권한은 저장된 작성자로 판정한다
        Long senderId = message.getMessageType() == MessageType.DONATION ? null : message.getSenderId();
        return new ChatHistoryItem(message.getId(), message.getBroadcastId(), senderId, senderNickname,
                message.getMessageType(), message.visibleContent().orElse(null), message.getDonationAmount(),
                message.getCreatedAt());
    }
}
