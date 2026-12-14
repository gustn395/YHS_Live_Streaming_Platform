package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageType;
import java.time.Instant;

/** 기록 조회 항목(원문 4.4 7필드, CH-D012 (4)). 닉네임은 조회 시점의 회원 닉네임이다(CH-D009). */
public record ChatHistoryItem(long messageId, long broadcastId, long senderId, String senderNickname,
                              MessageType messageType, String content, Instant createdAt) {

    /**
     * 저장된 메시지와 작성자 닉네임으로 항목을 만든다. 기록 조회와 실시간 전파가 같은 필드를 쓰게 하는 유일한 생성 경로다(CH-D012 (4)).
     *
     * @throws IllegalStateException 논리 삭제된 메시지(본문을 내보내지 않는다, CH-D007 (3))
     */
    static ChatHistoryItem of(ChatMessage message, String senderNickname) {
        String content = message.visibleContent().orElseThrow(() -> new IllegalStateException(
                "deleted chat message cannot be exposed: messageId=" + message.getId()));
        return new ChatHistoryItem(message.getId(), message.getBroadcastId(), message.getSenderId(), senderNickname,
                message.getMessageType(), content, message.getCreatedAt());
    }
}
