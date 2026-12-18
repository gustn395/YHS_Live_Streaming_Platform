package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.ChatSessionEndSubscriptionIntegrationTest.EndedSessions;
import com.yhs.livestreaming.chat.ChatSessionEndSubscriptionIntegrationTest.HoldingRegistry;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

/**
 * {@link ChatSessionEndSubscriptionIntegrationTest}의 관찰 장치 자체를 확인한다(서버 없이). 종료 신호가 대기보다 먼저 와도 잃지 않는지,
 * 이전 테스트의 늦은 신호가 섞이지 않는지, 브로커 스레드에서 생긴 시간 초과·예외가 테스트 스레드의 실패로 올라오는지 본다.
 */
class ChatSessionEndProbesTest {

    private static final Duration SHORT = Duration.ofMillis(200);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @AfterEach
    void stop() {
        worker.shutdownNow();
    }

    @Test
    void disconnectHandledBeforeTheWaitIsNotLost() throws Exception {
        EndedSessions ended = new EndedSessions(SHORT);
        ended.record("s-1");

        assertThat(ended.awaitDisconnects("s-1", 1)).isTrue();
        assertThat(ended.awaitDisconnects("s-1", 2)).as("두 번째 처리는 아직 없다").isFalse();
    }

    @Test
    void disconnectHandledDuringTheWaitWakesIt() throws Exception {
        EndedSessions ended = new EndedSessions(Duration.ofSeconds(5));
        Future<?> later = worker.submit(() -> {
            Thread.sleep(100);
            ended.record("s-1");
            return null;
        });

        assertThat(ended.awaitDisconnects("s-1", 1)).isTrue();
        later.get(5, TimeUnit.SECONDS);
    }

    /** 이전 테스트에서 센 횟수는 비우면 남지 않고, 비운 뒤 늦게 온 이전 세션의 신호는 다른 세션의 대기를 채우지 않는다. */
    @Test
    void previousTestSignalsDoNotLeakIntoTheNextTest() throws Exception {
        EndedSessions ended = new EndedSessions(SHORT);
        ended.record("previous");
        ended.reset();
        assertThat(ended.awaitDisconnects("previous", 1)).as("비운 뒤에는 이전 횟수가 없다").isFalse();

        ended.record("previous"); // 이전 테스트의 늦은 콜백

        assertThat(ended.awaitDisconnects("current", 1)).isFalse();
    }

    /** 멈춘 등록을 풀어 주지 않으면 등록을 계속하지 않고, 테스트 스레드의 대기가 실패한다. */
    @Test
    void heldRegistrationTimeoutFailsOnTheTestThread() throws Exception {
        DefaultSubscriptionRegistry delegate = new DefaultSubscriptionRegistry();
        HoldingRegistry held = new HoldingRegistry(delegate, "late", SHORT);
        worker.submit(() -> held.registerSubscription(subscribe()));
        held.awaitReached();

        assertThatThrownBy(held::awaitRegistrationReturned).isInstanceOf(AssertionError.class)
                .cause().hasMessageContaining("등록을 풀어 주지 않았다");
        assertThat(delegate.findSubscriptions(message()).isEmpty()).as("등록을 계속하지 않았다").isTrue();
    }

    /** 브로커 스레드에서 위임 registry가 던진 예외가 테스트 스레드의 실패 원인으로 올라온다. */
    @Test
    void workerExceptionFailsOnTheTestThread() throws Exception {
        DefaultSubscriptionRegistry delegate = new DefaultSubscriptionRegistry() {
            @Override
            protected void addSubscriptionInternal(String sessionId, String subscriptionId, String destination,
                                                   Message<?> message) {
                throw new IllegalStateException("registration failed");
            }
        };
        HoldingRegistry held = new HoldingRegistry(delegate, "late", Duration.ofSeconds(5));
        Future<?> task = worker.submit(() -> held.registerSubscription(subscribe()));
        held.awaitReached();
        held.release();

        assertThatThrownBy(held::awaitRegistrationReturned).isInstanceOf(AssertionError.class)
                .cause().isInstanceOf(IllegalStateException.class).hasMessage("registration failed");
        assertThatThrownBy(() -> task.get(5, TimeUnit.SECONDS)).as("브로커 쪽에도 예외를 그대로 던진다")
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    /** 테스트 본문이 먼저 실패해도, 멈춘 등록을 풀었을 때 브로커 스레드에서 난 예외가 그 실패에 덧붙는다. */
    @Test
    void workerExceptionIsAttachedWhenTheTestBodyFailsFirst() throws Exception {
        DefaultSubscriptionRegistry delegate = new DefaultSubscriptionRegistry() {
            @Override
            protected void addSubscriptionInternal(String sessionId, String subscriptionId, String destination,
                                                   Message<?> message) {
                throw new IllegalStateException("registration failed");
            }
        };
        HoldingRegistry held = new HoldingRegistry(delegate, "late", Duration.ofSeconds(5));
        worker.submit(() -> held.registerSubscription(subscribe()));
        held.awaitReached();
        AssertionError primary = new AssertionError("test body failed");

        held.attachBrokerFailureTo(primary);

        assertThat(primary.getSuppressed()).singleElement().isInstanceOf(IllegalStateException.class);
    }

    private static Message<byte[]> subscribe() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId("s-1");
        accessor.setSubscriptionId("sub-1");
        accessor.setDestination("/topic/chat/1");
        accessor.setReceipt("late");
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> message() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.MESSAGE);
        accessor.setDestination("/topic/chat/1");
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
