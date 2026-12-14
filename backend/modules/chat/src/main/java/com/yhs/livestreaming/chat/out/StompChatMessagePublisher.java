package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.app.ChatHistoryItem;
import com.yhs.livestreaming.chat.app.ChatMessagePublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * 커밋된 메시지를 방송 Topic({@code /topic/chat/{broadcastId}})에 {@code CHAT_MESSAGE} 이벤트로 보낸다(CH-D018, stomp-protocol 3장).
 * data는 기록 조회 항목과 같은 필드다(CH-D012 (4)). Simple Broker로 보내며 실패는 호출자(유스케이스)가 처리한다(CH-D024).
 */
@Component
class StompChatMessagePublisher implements ChatMessagePublisher {

    static final String TYPE = "CHAT_MESSAGE";

    private final SimpMessagingTemplate messaging;

    StompChatMessagePublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    @Override
    public void publish(ChatHistoryItem message) {
        messaging.convertAndSend("/topic/chat/" + message.broadcastId(), new ChatEvent(TYPE, message));
    }

    /** 이벤트 봉투 {@code {type, data}}(stomp-protocol 3장). */
    record ChatEvent(String type, ChatHistoryItem data) {
    }
}
