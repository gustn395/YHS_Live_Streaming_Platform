package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.broker.SubscriptionRegistry;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.AbstractMessageChannel;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.util.MultiValueMap;
import org.springframework.beans.factory.config.BeanPostProcessor;
import java.util.ArrayList;
import java.util.List;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;

/**
 * 연결 종료 뒤에 늦게 처리된 SUBSCRIBE(CH-D067). 실제 서버에서 SUBSCRIBE의 브로커 등록을 멈춰 둔 채 연결을 끝내고(정상 DISCONNECT,
 * 비정상 종료, heartbeat 끊김), 브로커가 그 종료를 처리한 뒤에 등록을 풀어 준다. 그 세션의 구독이 Spring registry와 등록 기록 어디에도
 * 남지 않아야 한다. heartbeat는 끊김을 빨리 확인하려고 300ms로 줄인다(서버는 900ms 동안 아무것도 못 받으면 끊는다).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties =
        "chat.websocket.heartbeat-interval=300ms")
@AppIntegrationTest
class ChatSessionEndSubscriptionIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private EndedSessions ended;

    private ChatSendFixtures f;

    @BeforeEach
    void setUp() {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        f.cleanUp();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DISCONNECT", "abort"})
    void subscribeHeldUntilTheSessionEndedLeavesNothing(String end) throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient client = f.anonymousConnected();
        assertLateSubscriptionLeavesNothing(client, "/topic/chat/" + broadcast, end);
    }

    /** 개인 오류 큐 구독은 다른 처리기가 브로커 채널로 넘긴다. 그 경로도 같다. */
    @ParameterizedTest
    @ValueSource(strings = {"DISCONNECT", "abort"})
    void personalErrorQueueHeldUntilTheSessionEndedLeavesNothing(String end) throws Exception {
        RawStompClient client = f.memberConnected(f.accessToken(f.member("viewer01")));
        assertLateSubscriptionLeavesNothing(client, "/user/queue/errors", end);
    }

    /**
     * heartbeat가 끊기면 브로커는 인바운드 DISCONNECT 없이 그 세션의 구독을 먼저 지우고(종료 표시 없음), 소켓이 닫힌 뒤 Spring이 보내는
     * DISCONNECT 때 표시가 달리며 한 번 더 지운다. 두 정리가 모두 끝난 뒤에 처리된 SUBSCRIBE는 표시가 막는다.
     */
    @Test
    void subscribeHeldPastHeartbeatLossLeavesNothing() throws Exception {
        assertHeartbeatLossLeavesNothing(false);
    }

    /** 두 정리 사이(표시가 아직 없을 때)에 처리된 SUBSCRIBE는 등록되지만, 뒤따르는 표시된 DISCONNECT의 정리가 지운다. */
    @Test
    void subscribeRegisteredBetweenHeartbeatLossAndSocketCloseLeavesNothing() throws Exception {
        assertHeartbeatLossLeavesNothing(true);
    }

    private void assertHeartbeatLossLeavesNothing(boolean releaseAtFirstCleanup) throws Exception {
        long broadcast = f.liveBroadcast();
        String csrf = RawStompClient.issueCsrf(port);
        RawStompClient client = RawStompClient.open(port, ChatSendFixtures.ORIGIN, "XSRF-TOKEN=" + csrf);
        SimpleBrokerMessageHandler broker = context.getBean(SimpleBrokerMessageHandler.class);
        SubscriptionRegistry original = broker.getSubscriptionRegistry();
        HoldingRegistry held = new HoldingRegistry(original, "late");
        held.releaseAtFirstCleanup = releaseAtFirstCleanup;
        try {
            client.connect(csrf, "300,300");
            assertThat(client.next().command()).isEqualTo("CONNECTED");
            broker.setSubscriptionRegistry(held);
            client.subscribeWithReceipt("late", "/topic/chat/" + broadcast, "late");
            held.awaitReached();
            // 이제 아무것도 보내지 않는다. 서버가 침묵을 알아내 구독을 지우고 연결을 닫으면 인바운드 DISCONNECT가 한 번 온다
            CountDownLatch disconnected = ended.expect(held.sessionId, 1);
            assertThat(disconnected.await(10, TimeUnit.SECONDS)).as("소켓 종료 뒤의 DISCONNECT 처리").isTrue();
            assertThat(held.cleanups.get()).as("heartbeat 끊김 정리 + DISCONNECT 정리").isEqualTo(2);
        } finally {
            held.release();
            broker.setSubscriptionRegistry(original);
            client.abort();
        }
        held.awaitRegistrationReturned();

        assertThat(springSessions((DefaultSubscriptionRegistry) original)).doesNotContainKey(held.sessionId);
        assertThat(recordedSessions(original)).doesNotContainKey(held.sessionId);
    }

    private void assertLateSubscriptionLeavesNothing(RawStompClient client, String destination, String end)
            throws Exception {
        SimpleBrokerMessageHandler broker = context.getBean(SimpleBrokerMessageHandler.class);
        SubscriptionRegistry original = broker.getSubscriptionRegistry();
        HoldingRegistry held = new HoldingRegistry(original, "late");
        broker.setSubscriptionRegistry(held);
        try {
            client.subscribeWithReceipt("late", destination, "late");
            held.awaitReached();
            // 클라이언트 DISCONNECT 뒤에는 연결이 닫히면서 Spring이 DISCONNECT를 한 번 더 보낸다. 둘 다 처리된 뒤에 풀어야 늦은 등록을
            // 정리할 종료가 더 없는 상황이 된다
            CountDownLatch disconnected = ended.expect(held.sessionId, end.equals("abort") ? 1 : 2);
            if (end.equals("abort")) {
                client.abort();
            } else {
                client.send("DISCONNECT", Map.of(), null);
            }
            assertThat(disconnected.await(10, TimeUnit.SECONDS)).as("브로커의 종료 처리").isTrue();
        } finally {
            held.release();
            broker.setSubscriptionRegistry(original);
        }
        held.awaitRegistrationReturned();

        assertThat(springSessions((DefaultSubscriptionRegistry) original)).doesNotContainKey(held.sessionId);
        assertThat(recordedSessions(original)).doesNotContainKey(held.sessionId);
    }

    /** Spring 세션 registry의 원본: 세션 ID → 세션 정보. 구독이 남아 있으면 세션이 남는다. */
    @SuppressWarnings("unchecked")
    private static Map<String, ?> springSessions(DefaultSubscriptionRegistry registry) throws Exception {
        Field sessionRegistry = DefaultSubscriptionRegistry.class.getDeclaredField("sessionRegistry");
        sessionRegistry.setAccessible(true);
        Object value = sessionRegistry.get(registry);
        Field sessionsField = value.getClass().getDeclaredField("sessions");
        sessionsField.setAccessible(true);
        return (Map<String, ?>) sessionsField.get(value);
    }

    /** 등록 기록(chat.in.websocket 패키지 내부): 세션 ID → 구독. */
    @SuppressWarnings("unchecked")
    private static Map<String, ?> recordedSessions(SubscriptionRegistry registry) throws Exception {
        Field records = registry.getClass().getDeclaredField("records");
        records.setAccessible(true);
        return (Map<String, ?>) records.get(registry);
    }

    /** 그 receipt의 SUBSCRIBE만 브로커 등록 직전에 멈춘다. 운영 스레드·순서 설정은 그대로다. */
    private static final class HoldingRegistry implements SubscriptionRegistry {
        private final SubscriptionRegistry delegate;
        private final String heldReceipt;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final CountDownLatch returned = new CountDownLatch(1);
        private volatile String sessionId;
        /** 그 세션의 전체 해제 횟수. */
        private final AtomicInteger cleanups = new AtomicInteger();
        /** 첫 전체 해제가 끝나면 멈춘 등록을 풀고, 등록이 끝날 때까지 그 해제를 돌려주지 않는다(다음 종료 처리가 그 뒤에 온다). */
        private volatile boolean releaseAtFirstCleanup;

        HoldingRegistry(SubscriptionRegistry delegate, String heldReceipt) {
            this.delegate = delegate;
            this.heldReceipt = heldReceipt;
        }

        void awaitReached() throws InterruptedException {
            assertThat(reached.await(10, TimeUnit.SECONDS)).as("등록 직전에 멈춤").isTrue();
        }

        void release() {
            released.countDown();
        }

        void awaitRegistrationReturned() throws InterruptedException {
            assertThat(returned.await(10, TimeUnit.SECONDS)).as("멈췄던 등록이 끝남").isTrue();
        }

        @Override
        public void registerSubscription(Message<?> subscribeMessage) {
            if (!heldReceipt.equals(StompHeaderAccessor.wrap(subscribeMessage).getReceipt())) {
                delegate.registerSubscription(subscribeMessage);
                return;
            }
            sessionId = SimpMessageHeaderAccessor.getSessionId(subscribeMessage.getHeaders());
            reached.countDown();
            try {
                released.await(10, TimeUnit.SECONDS);
                delegate.registerSubscription(subscribeMessage);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                returned.countDown();
            }
        }

        @Override
        public void unregisterSubscription(Message<?> unsubscribeMessage) {
            delegate.unregisterSubscription(unsubscribeMessage);
        }

        @Override
        public void unregisterAllSubscriptions(String sessionId) {
            delegate.unregisterAllSubscriptions(sessionId);
            if (sessionId.equals(this.sessionId) && cleanups.incrementAndGet() == 1 && releaseAtFirstCleanup) {
                release();
                try {
                    awaitRegistrationReturned();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        @Override
        public MultiValueMap<String, String> findSubscriptions(Message<?> message) {
            return delegate.findSubscriptions(message);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {

        @Bean
        static EndedSessions endedSessions() {
            return new EndedSessions();
        }
    }

    /** 브로커가 그 세션의 DISCONNECT 처리를 마친 것을 알린다. 인바운드 채널이 만들어질 때 한 번 건다. */
    static class EndedSessions implements ExecutorChannelInterceptor, BeanPostProcessor {

        private final Map<String, CountDownLatch> expected = new ConcurrentHashMap<>();

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (beanName.equals("clientInboundChannel") && bean instanceof AbstractMessageChannel inbound) {
                List<ChannelInterceptor> interceptors = new ArrayList<>(inbound.getInterceptors());
                interceptors.add(0, this);
                inbound.setInterceptors(interceptors);
            }
            return bean;
        }

        CountDownLatch expect(String sessionId, int disconnects) {
            return expected.computeIfAbsent(sessionId, id -> new CountDownLatch(disconnects));
        }

        @Override
        public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                        Exception failure) {
            if (handler instanceof SimpleBrokerMessageHandler
                    && SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.DISCONNECT) {
                CountDownLatch latch = expected.get(SimpMessageHeaderAccessor.getSessionId(message.getHeaders()));
                if (latch != null) {
                    latch.countDown();
                }
            }
        }
    }
}
