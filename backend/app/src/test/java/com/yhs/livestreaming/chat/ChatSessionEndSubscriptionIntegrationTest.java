package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.lang.reflect.Field;
import java.util.Map;
import java.time.Duration;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
        ended.reset();
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
    }

    @AfterEach
    void cleanUp() {
        f.cleanUp();
        ended.reset();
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
            // 이제 아무것도 보내지 않는다. 서버가 침묵을 알아내 구독을 지우고 연결을 닫으면 인바운드 DISCONNECT가 한 번 온다.
            // 처리 횟수는 늘 먼저 기록되므로 이 대기보다 일찍 처리돼도 놓치지 않는다
            assertThat(ended.awaitDisconnects(held.sessionId, 1)).as("소켓 종료 뒤의 DISCONNECT 처리").isTrue();
            assertThat(held.cleanups.get()).as("heartbeat 끊김 정리 + DISCONNECT 정리").isEqualTo(2);
        } catch (Throwable primary) {
            held.attachBrokerFailureTo(primary);
            throw primary;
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
        try {
            broker.setSubscriptionRegistry(held);
            client.subscribeWithReceipt("late", destination, "late");
            held.awaitReached();
            if (end.equals("abort")) {
                client.abort();
            } else {
                client.send("DISCONNECT", Map.of(), null);
            }
            // 클라이언트 DISCONNECT 뒤에는 연결이 닫히면서 Spring이 DISCONNECT를 한 번 더 보낸다. 둘 다 처리된 뒤에 풀어야 늦은 등록을
            // 정리할 종료가 더 없는 상황이 된다
            assertThat(ended.awaitDisconnects(held.sessionId, end.equals("abort") ? 1 : 2)).as("브로커의 종료 처리")
                    .isTrue();
        } catch (Throwable primary) {
            held.attachBrokerFailureTo(primary);
            throw primary;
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

    /**
     * 그 receipt의 SUBSCRIBE만 브로커 등록 직전에 멈춘다. 운영 스레드·순서 설정은 그대로다. 멈춘 등록과 첫 정리 훅은 브로커 스레드에서 돌므로,
     * 거기서 생긴 시간 초과·예외는 {@link #failure}에 남기고 테스트 스레드의 {@link #awaitRegistrationReturned()}가 실패로 올린다.
     */
    static final class HoldingRegistry implements SubscriptionRegistry {
        private final SubscriptionRegistry delegate;
        private final String heldReceipt;
        private final Duration limit;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final CountDownLatch returned = new CountDownLatch(1);
        private static final Duration RETURN_GRACE = Duration.ofSeconds(5);
        /** 브로커 스레드에서 처음 생긴 실패. */
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        /** 멈춘 등록이 위임 registry까지 예외 없이 끝났는지. */
        private volatile boolean registered;
        private volatile String sessionId;
        /** 그 세션의 전체 해제 횟수. */
        private final AtomicInteger cleanups = new AtomicInteger();
        /** 첫 전체 해제가 끝나면 멈춘 등록을 풀고, 등록이 끝날 때까지 그 해제를 돌려주지 않는다(다음 종료 처리가 그 뒤에 온다). */
        private volatile boolean releaseAtFirstCleanup;

        HoldingRegistry(SubscriptionRegistry delegate, String heldReceipt) {
            this(delegate, heldReceipt, Duration.ofSeconds(10));
        }

        HoldingRegistry(SubscriptionRegistry delegate, String heldReceipt, Duration limit) {
            this.delegate = delegate;
            this.heldReceipt = heldReceipt;
            this.limit = limit;
        }

        void awaitReached() throws InterruptedException {
            assertThat(reached.await(limit.toMillis(), TimeUnit.MILLISECONDS)).as("등록 직전에 멈춤").isTrue();
        }

        void release() {
            released.countDown();
        }

        /**
         * 테스트 스레드에서 부른다. 멈췄던 등록이 끝나기를 기다리고, 브로커 스레드의 실패와 등록 미완료를 테스트 실패로 올린다. 등록 쪽의 해제
         * 대기({@code limit})가 먼저 끝나 그 시간 초과가 기록되도록 {@link #RETURN_GRACE}만큼 더 기다린다(등록이 끝나면 바로 돌아온다).
         */
        void awaitRegistrationReturned() throws InterruptedException {
            assertThat(returned.await(limit.plus(RETURN_GRACE).toMillis(), TimeUnit.MILLISECONDS)).as("멈췄던 등록이 끝남")
                    .isTrue();
            Throwable cause = failure.get();
            if (cause != null) {
                throw new AssertionError("브로커 스레드에서 실패했다", cause);
            }
            assertThat(registered).as("멈췄던 등록이 위임 registry까지 끝남").isTrue();
        }

        private void recordFailure(Throwable cause) {
            failure.compareAndSet(null, cause);
        }

        /** 테스트 본문이 먼저 실패했을 때 부른다. 멈춘 등록을 풀고 잠시 기다린 뒤, 브로커 스레드 쪽 실패가 있으면 그 실패에 덧붙인다. */
        void attachBrokerFailureTo(Throwable primary) {
            release();
            try {
                returned.await(RETURN_GRACE.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            Throwable cause = failure.get();
            if (cause != null && cause != primary) {
                primary.addSuppressed(cause);
            }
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
                if (!released.await(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                    recordFailure(new AssertionError("등록을 풀어 주지 않았다(" + limit + ")"));
                    return; // 등록을 계속하지 않는다
                }
                delegate.registerSubscription(subscribeMessage);
                registered = true;
            } catch (InterruptedException interrupted) {
                recordFailure(interrupted);
                Thread.currentThread().interrupt();
            } catch (RuntimeException | Error failed) {
                recordFailure(failed);
                throw failed;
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
            try {
                delegate.unregisterAllSubscriptions(sessionId);
            } catch (RuntimeException | Error failed) {
                if (sessionId.equals(this.sessionId)) {
                    recordFailure(failed);
                }
                throw failed;
            }
            if (sessionId.equals(this.sessionId) && cleanups.incrementAndGet() == 1 && releaseAtFirstCleanup) {
                release();
                try { // 브로커 스레드라 단언하지 않고 실패만 남긴다
                    if (!returned.await(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                        recordFailure(new AssertionError("첫 정리에서 등록 완료를 기다리다 시간이 지났다(" + limit + ")"));
                    }
                } catch (InterruptedException interrupted) {
                    recordFailure(interrupted);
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

    /**
     * 브로커가 DISCONNECT 처리를 마친 횟수를 세션마다 센다. 인바운드 채널이 만들어질 때 한 번 건다. 횟수는 대기 여부와 관계없이 늘 먼저
     * 기록하므로, 처리가 대기보다 먼저 끝나도 신호를 잃지 않는다. 테스트마다 {@link #reset()}으로 비운다. 이전 테스트의 늦은 콜백은 그 테스트의
     * 세션 ID로만 기록돼 다른 세션의 대기에 섞이지 않는다.
     */
    static class EndedSessions implements ExecutorChannelInterceptor, BeanPostProcessor {

        /** 세션 ID → DISCONNECT 처리 횟수. 이 객체의 모니터로 보호한다. */
        private final Map<String, Integer> handled = new HashMap<>();
        private final Duration limit;

        EndedSessions() {
            this(Duration.ofSeconds(10));
        }

        EndedSessions(Duration limit) {
            this.limit = limit;
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (beanName.equals("clientInboundChannel") && bean instanceof AbstractMessageChannel inbound) {
                List<ChannelInterceptor> interceptors = new ArrayList<>(inbound.getInterceptors());
                interceptors.add(0, this);
                inbound.setInterceptors(interceptors);
            }
            return bean;
        }

        synchronized void reset() {
            handled.clear();
        }

        /** 그 세션의 DISCONNECT가 {@code disconnects}번 처리될 때까지 기다린다. 이미 처리된 횟수부터 센다. */
        synchronized boolean awaitDisconnects(String sessionId, int disconnects) throws InterruptedException {
            long deadline = System.nanoTime() + limit.toNanos();
            while (handled.getOrDefault(sessionId, 0) < disconnects) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return false;
                }
                TimeUnit.NANOSECONDS.timedWait(this, left);
            }
            return true;
        }

        @Override
        public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                        Exception failure) {
            if (handler instanceof SimpleBrokerMessageHandler
                    && SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.DISCONNECT) {
                record(SimpMessageHeaderAccessor.getSessionId(message.getHeaders()));
            }
        }

        synchronized void record(String sessionId) {
            handled.merge(sessionId, 1, Integer::sum);
            notifyAll();
        }
    }
}
