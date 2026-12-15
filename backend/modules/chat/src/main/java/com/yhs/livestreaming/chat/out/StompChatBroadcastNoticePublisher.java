package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.chat.app.ChatBroadcastNoticePublisher;
import java.time.Instant;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * 방송 상태·삭제 알림을 방송 Topic에 보낸다(CH-D028·CH-D030, stomp-protocol 3.1절). Topic은 비로그인도 구독하므로 계약한 필드만 담고
 * 소유자·송출 세션·이벤트 ID는 담지 않는다. 실패는 호출자가 격리한다(CH-D032).
 */
@Component
class StompChatBroadcastNoticePublisher implements ChatBroadcastNoticePublisher {

    static final String STATUS_CHANGED = "BROADCAST_STATUS_CHANGED";
    static final String DELETED = "BROADCAST_DELETED";

    private final SimpMessagingTemplate messaging;

    StompChatBroadcastNoticePublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    @Override
    public void publishStatusChanged(long broadcastId, BroadcastState status, Instant occurredAt) {
        send(broadcastId, STATUS_CHANGED, new StatusChanged(broadcastId, status, occurredAt));
    }

    @Override
    public void publishDeleted(long broadcastId, Instant occurredAt) {
        send(broadcastId, DELETED, new Deleted(broadcastId, occurredAt));
    }

    private void send(long broadcastId, String type, Object data) {
        messaging.convertAndSend(ChatTopicEvent.destination(broadcastId), new ChatTopicEvent(type, data));
    }

    record StatusChanged(long broadcastId, BroadcastState status, Instant occurredAt) {
    }

    record Deleted(long broadcastId, Instant occurredAt) {
    }
}
