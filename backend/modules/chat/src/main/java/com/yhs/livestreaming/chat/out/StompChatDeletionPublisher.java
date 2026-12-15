package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.app.ChatDeletionPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * 메시지 삭제를 방송 Topic에 {@code MESSAGE_DELETED}로 보낸다(CH-D018, stomp-protocol 3.1절). Topic은 비로그인도 구독하므로 계약한
 * 필드만 담고 삭제한 회원은 담지 않는다(CH-D039). 실패는 호출자가 처리한다(CH-D037).
 */
@Component
class StompChatDeletionPublisher implements ChatDeletionPublisher {

    static final String TYPE = "MESSAGE_DELETED";

    private final SimpMessagingTemplate messaging;

    StompChatDeletionPublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    @Override
    public void publishMessageDeleted(long broadcastId, long messageId) {
        messaging.convertAndSend(ChatTopicEvent.destination(broadcastId),
                new ChatTopicEvent(TYPE, new Deleted(broadcastId, messageId)));
    }

    record Deleted(long broadcastId, long messageId) {
    }
}
