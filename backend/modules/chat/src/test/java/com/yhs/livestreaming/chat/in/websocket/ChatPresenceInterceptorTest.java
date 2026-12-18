package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Connection;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Registrations;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.messaging.support.MessageBuilder;

/** CH-T027(등록 확인 몫): 실제 Simple Broker가 프레임을 처리한 뒤 registry의 등록 여부로 집계 대상을 정한다(CH-D044 (1)). */
class ChatPresenceInterceptorTest {

    private static final String TOPIC = "/topic/chat/10";

    private final ExecutorSubscribableChannel inbound = new ExecutorSubscribableChannel();
    private final SimpleBrokerMessageHandler broker = new SimpleBrokerMessageHandler(inbound,
            new ExecutorSubscribableChannel(), new ExecutorSubscribableChannel(), List.of("/topic", "/queue"));
    private final ChatPresenceService presence = mock(ChatPresenceService.class);
    private final RecordedSubscriptionRegistry subscriptions = new RecordedSubscriptionRegistry();
    private final Map<String, Map<String, Object>> attributes = new HashMap<>();
    private final List<String> calls = new ArrayList<>();
    private final Set<Connection> connections = new HashSet<>();

    @BeforeEach
    void setUp() {
        broker.setSubscriptionRegistry(subscriptions);
        inbound.addInterceptor(new ChatPresenceInterceptor(presence, subscriptions));
        doAnswer(call -> {
            connections.add(call.getArgument(0));
            Registrations registrations = call.getArgument(3);
            calls.add("sub " + call.getArgument(1) + " " + call.getArgument(2) + " "
                    + registrations.contains(call.getArgument(2), call.getArgument(1)));
            return null;
        }).when(presence).subscribed(any(), anyString(), anyLong(), any());
        doAnswer(call -> {
            connections.add(call.getArgument(0));
            Registrations registrations = call.getArgument(2);
            calls.add("unsub " + call.getArgument(1) + " " + registrations.contains(10, call.getArgument(1)));
            return null;
        }).when(presence).unsubscribed(any(), anyString(), any());
        doAnswer(call -> {
            connections.add(call.getArgument(0));
            Registrations registrations = call.getArgument(2);
            calls.add("else " + call.getArgument(1) + " "
                    + registrations.contains(ChatPresenceTracker.OTHER_DESTINATION, call.getArgument(1)));
            return null;
        }).when(presence).subscribedElsewhere(any(), anyString(), any());
        doAnswer(call -> {
            connections.add(call.getArgument(0));
            calls.add("end");
            return null;
        }).when(presence).ended(any());
    }

    private void frame(StompCommand command, String session, String id, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(session);
        accessor.setSessionAttributes(attributes.computeIfAbsent(session, s -> new ConcurrentHashMap<>()));
        accessor.setSubscriptionId(id);
        accessor.setDestination(destination);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        inbound.send(message);
    }

    @Test
    void registeredSubscriptionIsReportedWithoutAReceiptHeader() {
        broker.start();
        frame(StompCommand.SUBSCRIBE, "s-1", "a", TOPIC);
        frame(StompCommand.UNSUBSCRIBE, "s-1", "a", null);

        assertThat(calls).containsExactly("sub a 10 true", "unsub a false");
        assertThat(connections).hasSize(1); // 같은 WebSocket 세션은 같은 연결이다
    }

    @Test
    void stoppedBrokerDoesNotCountAsRegistered() { // 멈춘 브로커는 예외 없이 프레임을 무시한다
        inbound.subscribe(broker);
        frame(StompCommand.SUBSCRIBE, "s-1", "a", TOPIC);

        assertThat(calls).allMatch(call -> call.endsWith("false"));
    }

    @Test
    void destinationsOutsideTheChatTopicAreIgnored() {
        broker.start();
        frame(StompCommand.SUBSCRIBE, "s-1", "b", "/topic/other/10");
        frame(StompCommand.SUBSCRIBE, "s-1", "c", "/topic/chat/9223372036854775808");

        assertThat(calls).isEmpty();
    }

    @Test
    void translatedErrorQueueIsReportedAsAnotherDestination() {
        broker.start();
        frame(StompCommand.SUBSCRIBE, "s-1", "a", "/queue/errors-users-1");
        frame(StompCommand.SUBSCRIBE, "s-1", "a", TOPIC); // 해제하지 않고 다시 쓴 ID

        assertThat(calls).first().isEqualTo("else a true");
        assertThat(connections).hasSize(1);
    }

    @Test
    void otherHandlersDoNotReportTheSubscription() {
        inbound.subscribe(message -> { });
        frame(StompCommand.SUBSCRIBE, "s-1", "a", TOPIC);

        assertThat(calls).isEmpty();
    }

    @Test
    void disconnectFrameEndsTheConnection() {
        broker.start();
        frame(StompCommand.SUBSCRIBE, "s-1", "a", TOPIC);
        frame(StompCommand.DISCONNECT, "s-1", null, null);

        assertThat(calls).containsExactly("sub a 10 true", "end");
        assertThat(connections).hasSize(1);
    }

    @Test
    void sessionsAreSeparateConnections() {
        broker.start();
        frame(StompCommand.SUBSCRIBE, "s-1", "a", TOPIC);
        frame(StompCommand.SUBSCRIBE, "s-2", "a", TOPIC);

        assertThat(connections).hasSize(2);
    }
}
