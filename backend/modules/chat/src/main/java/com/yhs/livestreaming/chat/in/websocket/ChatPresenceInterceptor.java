package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker;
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
 * 브로커까지 오지 않는다. 처리 순서가 바뀌거나 브로커가 프레임을 무시할 수 있어 등록 여부로 판단하고, 그 판단은 조회 캐시가 아니라
 * {@link RecordedSubscriptionRegistry}의 기록으로 한다(CH-D066).
 *
 * <p>개인 오류 큐({@code /user/queue/errors}) 구독은 Spring이 세션별 이름으로 바꿔 {@code brokerChannel}로 보낸다. 그 구독이 쓰는 ID를 Topic에
 * 다시 쓴 경우를 가려내려고 그 채널에도 건다(해제·종료는 인바운드 채널로만 온다).
 */
class ChatPresenceInterceptor implements ExecutorChannelInterceptor {

    /** 세션 속성 이름. 값은 {@link Connection}. 세션과 함께 사라진다. */
    private static final String CONNECTION = ChatPresenceInterceptor.class.getName() + ".CONNECTION";

    /** 개인 오류 큐가 브로커에 등록될 때의 이름({@code DefaultUserDestinationResolver}). 뒤에 WebSocket 세션 ID가 붙는다. */
    private static final String SESSION_ERRORS_PREFIX =
            ChatMessageAuthorizationManager.PERSONAL_ERRORS.substring("/user".length()) + "-user";

    private final ChatPresenceService presence;
    private final RecordedSubscriptionRegistry subscriptions;

    ChatPresenceInterceptor(ChatPresenceService presence, RecordedSubscriptionRegistry subscriptions) {
        this.presence = presence;
        this.subscriptions = subscriptions;
    }

    @Override
    public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                    Exception failure) {
        if (!(handler instanceof SimpleBrokerMessageHandler)) {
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
        String sessionErrors = SESSION_ERRORS_PREFIX + sessionId;
        Registrations registrations = (broadcastId, id) -> subscriptions.registered(sessionId, id,
                broadcastId == ChatPresenceTracker.OTHER_DESTINATION ? sessionErrors
                        : ChatMessageAuthorizationManager.TOPIC_PREFIX + broadcastId);
        if (type == SimpMessageType.UNSUBSCRIBE) {
            presence.unsubscribed(connection(headers), subscriptionId, registrations);
            return;
        }
        String destination = SimpMessageHeaderAccessor.getDestination(headers);
        if (sessionErrors.equals(destination)) {
            presence.subscribedElsewhere(connection(headers), subscriptionId, registrations);
            return;
        }
        Long broadcastId = broadcastId(destination);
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
