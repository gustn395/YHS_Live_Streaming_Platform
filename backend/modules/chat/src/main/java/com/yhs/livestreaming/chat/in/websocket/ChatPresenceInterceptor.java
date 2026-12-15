package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Connection;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Registrations;
import java.util.Map;
import java.util.regex.Matcher;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.ExecutorChannelInterceptor;

/**
 * Simple Broker가 구독·해제·종료 프레임을 처리한 뒤 접속 상태에 알린다(CH-D044). {@code receipt} 헤더와 관계없다. 인가에서 거부된 프레임은
 * 브로커까지 오지 않고, 처리 순서가 바뀌거나 브로커가 프레임을 무시해도 registry의 등록 여부로 판단하므로 잘못 세지 않는다.
 */
class ChatPresenceInterceptor implements ExecutorChannelInterceptor {

    /** 세션 속성 이름. 값은 {@link Connection}. 세션과 함께 사라진다. */
    private static final String CONNECTION = ChatPresenceInterceptor.class.getName() + ".CONNECTION";

    private final ChatPresenceService presence;

    ChatPresenceInterceptor(ChatPresenceService presence) {
        this.presence = presence;
    }

    @Override
    public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                    Exception failure) {
        if (!(handler instanceof SimpleBrokerMessageHandler broker)) {
            return;
        }
        MessageHeaders headers = message.getHeaders();
        SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(headers);
        if (type == SimpMessageType.DISCONNECT) {
            presence.ended(connection(headers));
            return;
        }
        String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(headers);
        if (subscriptionId == null || (type != SimpMessageType.SUBSCRIBE && type != SimpMessageType.UNSUBSCRIBE)) {
            return;
        }
        String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
        Registrations registrations = (broadcastId, id) -> BrokerSubscriptions.registered(broker,
                ChatMessageAuthorizationManager.TOPIC_PREFIX + broadcastId, sessionId, id);
        if (type == SimpMessageType.UNSUBSCRIBE) {
            presence.unsubscribed(connection(headers), subscriptionId, registrations);
            return;
        }
        Long broadcastId = broadcastId(SimpMessageHeaderAccessor.getDestination(headers));
        if (broadcastId != null) {
            presence.subscribed(connection(headers), subscriptionId, broadcastId, registrations);
        }
    }

    /** 그 WebSocket 세션의 연결 객체. 종료가 첫 구독 처리보다 먼저 와도 같은 객체에 종료가 남도록 없으면 만든다. */
    static Connection connection(MessageHeaders headers) {
        Map<String, Object> session = SimpMessageHeaderAccessor.getSessionAttributes(headers);
        String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
        if (session == null || sessionId == null) {
            throw new IllegalStateException("session attributes missing");
        }
        return (Connection) session.computeIfAbsent(CONNECTION, key -> new Connection(sessionId));
    }

    private static Long broadcastId(String destination) {
        if (destination == null) {
            return null;
        }
        Matcher topic = ChatMessageAuthorizationManager.TOPIC.matcher(destination);
        if (!topic.matches()) {
            return null;
        }
        try {
            return Long.valueOf(topic.group(1));
        } catch (NumberFormatException outOfRange) {
            return null;
        }
    }
}
