package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/** CH-T054 (1)~(3)·(5): ERROR를 보낸 뒤 한 번만 종료하고, 앞 전송이 막히면 마감에 종료한다(CH-D070). */
class ErrorThenCloseSessionTest {

    private static final int LIMIT_MS = 1_000;
    /** 마감 시각을 재는 테스트의 한도. 잘못 계산하면 800ms 이상 늦어지게 해 느린 환경의 지연과 구별한다. */
    private static final int MEASURED_LIMIT_MS = 1_500;
    /** 앞 프레임과 ERROR가 한도를 나눠 쓰는 테스트의 한도. 스레드가 절반(1.5초)까지 늦어도 순서가 바뀌지 않는다. */
    private static final int SHARED_LIMIT_MS = 3_000;
    private static final TextMessage ERROR = new TextMessage("ERROR\nmessage:AUTH_ACCESS_DENIED\n\n\0");
    private static final TextMessage FRAME = new TextMessage("MESSAGE\n\nx\0");
    private static final TextMessage SECOND = new TextMessage("MESSAGE\n\ny\0");

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private final WebSocketSession socket = mock(WebSocketSession.class);
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    /** 소켓에 일어난 일의 순서. */
    private final List<String> events = new CopyOnWriteArrayList<>();
    private volatile CountDownLatch entered = new CountDownLatch(1);
    private volatile CountDownLatch gate = new CountDownLatch(0);
    private volatile String blockedPayload;
    private volatile Thread writer;
    private ChatSessionCloser closer;
    private ErrorThenCloseSession session;

    @BeforeEach
    void setUp() throws Exception {
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
        closer = new ChatSessionCloser(scheduler, new ChatLimitWarnings(Clock.systemUTC()), 1, 10,
                Duration.ofMillis(5));
        given(socket.getAttributes()).willReturn(attributes);
        willAnswer(call -> {
            writer = Thread.currentThread();
            String payload = call.<TextMessage>getArgument(0).getPayload();
            if (payload.equals(blockedPayload)) {
                entered.countDown();
                gate.await(20, TimeUnit.SECONDS);
            }
            events.add(payload.substring(0, payload.indexOf('\n')) + (payload.contains("y") ? "2" : ""));
            return null;
        }).given(socket).sendMessage(any());
        willAnswer(call -> events.add("close " + call.<CloseStatus>getArgument(0).getCode()))
                .given(socket).close(any());
        session = ErrorThenCloseSession.decorate(socket, LIMIT_MS, 200, closer);
    }

    @AfterEach
    void tearDown() {
        gate.countDown();
        closer.destroy();
        scheduler.shutdown();
    }

    @Test
    void errorIsWrittenThenClosedImmediatelyWhenNothingIsBeingSent() throws Exception {
        rejectLikeSpring();

        assertThat(events).containsExactly("ERROR", "close 1002");
        assertThat(timers()).isZero();
    }

    @Test
    void errorWaitsForThePrecedingAndBufferedFramesAndIsTheLastFrame() throws Exception {
        CompletableFuture<Void> sending = blockSending(FRAME);
        session.sendMessage(SECOND); // 종료가 정해지기 전에 연결 버퍼에 들어간 프레임

        rejectLikeSpring();
        session.sendMessage(FRAME); // 정해진 뒤 새로 생긴 프레임
        assertThat(events).isEmpty();
        gate.countDown();
        sending.get(5, TimeUnit.SECONDS);

        assertThat(events).containsExactly("MESSAGE", "MESSAGE2", "ERROR", "close 1002");
        assertThat(timers()).isZero();
    }

    @Test
    void deadlineIsCountedFromTheStartOfThePrecedingFrameAndNotExtendedByAnotherError() throws Exception {
        session = ErrorThenCloseSession.decorate(socket, MEASURED_LIMIT_MS, 200, closer);
        long started = System.nanoTime();
        blockSending(FRAME);
        Thread.sleep(800);

        rejectLikeSpring();
        Thread.sleep(200);
        rejectLikeSpring(); // 거부가 한 번 더 일어났다

        await(() -> !events.isEmpty());
        assertThat(Duration.ofNanos(System.nanoTime() - started))
                .isBetween(Duration.ofMillis(MEASURED_LIMIT_MS - 50), Duration.ofMillis(MEASURED_LIMIT_MS + 600));
        gate.countDown();
        Thread.sleep(100);
        assertThat(events.get(0)).isEqualTo("close 4500");
        assertThat(events).doesNotContain("ERROR").filteredOn(e -> e.startsWith("close")).hasSize(1);
    }

    @Test
    void deadlineIsNotExtendedByFinishedFrames() throws Exception {
        session = ErrorThenCloseSession.decorate(socket, MEASURED_LIMIT_MS, 200, closer);
        blockSending(FRAME);
        long started = System.nanoTime();
        session.sendMessage(SECOND);
        rejectLikeSpring();
        CountDownLatch first = gate;
        entered = new CountDownLatch(1);
        gate = new CountDownLatch(1);
        blockedPayload = SECOND.getPayload();
        Thread.sleep(800);
        first.countDown(); // 앞 프레임은 끝나고 다음 프레임이 막힌다
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

        await(() -> events.contains("close 4500"));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(MEASURED_LIMIT_MS + 600));
    }

    @Test
    void connectionIsClosedAtOnceWhenThePrecedingFrameIsAlreadyOverTheLimit() throws Exception {
        blockSending(FRAME);
        Thread.sleep(LIMIT_MS + 50);

        rejectLikeSpring();

        assertThat(events).containsExactly("close 4500"); // 기다리지 않는다
        assertThat(timers()).isZero();
    }

    @Test
    void blockedErrorItselfIsAlsoClosedAtTheDeadline() throws Exception {
        blockedPayload = ERROR.getPayload();
        gate = new CountDownLatch(1);
        CompletableFuture<Void> rejecting = async(this::rejectLikeSpring);

        await(() -> !events.isEmpty());

        assertThat(events).containsExactly("close 4500");
        gate.countDown();
        rejecting.get(5, TimeUnit.SECONDS);
        assertThat(events).filteredOn(e -> e.startsWith("close")).hasSize(1);
    }

    @Test
    void errorWrittenBeforeTheDeadlineClosesNormally() throws Exception {
        session = ErrorThenCloseSession.decorate(socket, 60_000, 200, closer); // 테스트 동안 마감이 오지 않는다
        CompletableFuture<Void> sending = blockSending(FRAME);
        rejectLikeSpring();
        assertThat(timers()).isEqualTo(1);

        gate.countDown();
        sending.get(5, TimeUnit.SECONDS);

        assertThat(events).containsExactly("MESSAGE", "ERROR", "close 1002");
        assertNothingLeft();
    }

    @Test
    void errorWrittenAfterTheDeadlineClosesAsUnreliableEvenIfItsOwnWriteWasShort() throws Exception {
        session = ErrorThenCloseSession.decorate(socket, SHARED_LIMIT_MS, 200, closer);
        CountDownLatch busy = occupyCloser();
        CompletableFuture<Void> sending = blockSending(FRAME);
        rejectLikeSpring();
        long requested = System.nanoTime(); // 마감은 늦어도 이때부터 한도만큼 뒤다
        letTheErrorStartAfterHalfTheLimit(requested);
        await(() -> closer.waiting() == 1 && elapsed(requested, SHARED_LIMIT_MS)); // 마감 종료가 차례를 기다린다

        gate.countDown();
        sending.get(5, TimeUnit.SECONDS);

        assertThat(events).containsExactly("MESSAGE", "ERROR", "close 4500");
        assertNothingLeft();
        busy.countDown();
    }

    @Test
    void deadlinePassingWhileWaitingForTheRightToCloseIsNotMissed() throws Exception {
        session = ErrorThenCloseSession.decorate(socket, SHARED_LIMIT_MS, 200, closer);
        CountDownLatch busy = occupyCloser();
        CompletableFuture<Void> sending = blockSending(FRAME);
        rejectLikeSpring();
        long requested = System.nanoTime();
        letTheErrorStartAfterHalfTheLimit(requested);
        synchronized (session) { // ERROR를 쓴 스레드가 종료 권한을 얻기 직전에 멈춘다
            gate.countDown();
            await(() -> events.contains("ERROR") && writer.getState() == Thread.State.BLOCKED);
            await(() -> closer.waiting() == 1 && elapsed(requested, SHARED_LIMIT_MS));
        }
        sending.get(5, TimeUnit.SECONDS);

        assertThat(events).containsExactly("MESSAGE", "ERROR", "close 4500");
        assertNothingLeft();
        busy.countDown();
    }

    @Test
    void errorWrittenWhileTheDeadlineCloseIsRunningDoesNotCloseAgain() throws Exception {
        CountDownLatch closing = new CountDownLatch(1);
        CountDownLatch finishClose = new CountDownLatch(1);
        willAnswer(call -> {
            events.add("close " + call.<CloseStatus>getArgument(0).getCode());
            closing.countDown();
            awaitQuietly(finishClose);
            return null;
        }).given(socket).close(any());
        session = ErrorThenCloseSession.decorate(socket, SHARED_LIMIT_MS, 200, closer);
        CompletableFuture<Void> sending = blockSending(FRAME);
        rejectLikeSpring();
        letTheErrorStartAfterHalfTheLimit(System.nanoTime());
        assertThat(closing.await(5, TimeUnit.SECONDS)).as("마감 종료 시작").isTrue();

        gate.countDown();
        sending.get(5, TimeUnit.SECONDS); // 진행 중인 종료를 기다리지 않는다
        finishClose.countDown();

        assertThat(events).containsExactly("MESSAGE", "close 4500", "ERROR");
        assertNothingLeft();
    }

    @Test
    void deadlineCloseArrivingAfterTheCompletedErrorTookTheRightDoesNotCloseAgain() throws Exception {
        willAnswer(call -> {
            await(ErrorThenCloseSessionTest::closerWaitsForTheRight); // 마감 종료가 실행을 시작했다
            return events.add("ERROR");
        }).given(socket).sendMessage(any());

        synchronized (session) { // 이 스레드가 ERROR를 쓰고 종료 권한을 먼저 얻는다
            rejectLikeSpring();
            assertThat(events).containsExactly("ERROR", "close 4500");
        }

        CountDownLatch lateCloseFinished = new CountDownLatch(1);
        closer.reserve(Duration.ZERO, lateCloseFinished::countDown); // 종료 스레드는 하나라 뒤늦은 종료 다음에 실행된다
        assertThat(lateCloseFinished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(events).containsExactly("ERROR", "close 4500");
        assertNothingLeft();
    }

    @RepeatedTest(20)
    void completionRacingWithTheDeadlineClosesOnce() throws Exception {
        session = ErrorThenCloseSession.decorate(socket, 30, 200, closer);
        CompletableFuture<Void> sending = blockSending(FRAME);
        rejectLikeSpring();
        Thread.sleep(29);
        gate.countDown();
        sending.get(5, TimeUnit.SECONDS);

        await(() -> events.stream().anyMatch(e -> e.startsWith("close")) && timers() == 0 && closer.waiting() == 0);
        Thread.sleep(20);
        assertThat(events).filteredOn(e -> e.startsWith("close")).hasSize(1);
    }

    @Test
    void failedErrorWriteClosesTheConnection() throws Exception {
        willAnswer(call -> {
            throw new IOException("x");
        }).given(socket).sendMessage(any());

        catchThrowable(this::rejectLikeSpring);

        assertThat(events).containsExactly("close 4500");
        assertThat(timers()).isZero();
    }

    @Test
    void errorAfterAFailedWriteClosesAtOnceInsteadOfWaitingForTheDeadline() throws Exception {
        willAnswer(call -> {
            throw new IOException("x");
        }).given(socket).sendMessage(any());
        catchThrowable(() -> session.sendMessage(FRAME)); // 실패한 스레드가 ERROR 요청을 아직 보지 못한 경우

        rejectLikeSpring();

        assertThat(events).containsExactly("close 4500");
        assertThat(timers()).isZero();
        verify(socket, times(1)).sendMessage(any());
    }

    @Test
    void errorOverTheBufferLimitClosesAsAnUnreliableConnection() throws Exception {
        blockSending(FRAME);
        session.sendMessage(new TextMessage("MESSAGE\n\n" + "z".repeat(180) + "\0"));

        rejectLikeSpring();

        assertThat(events).containsExactly("close 4500");
        assertThat(timers()).isZero();
    }

    @Test
    void timerIsRemovedWhenTheClientDisconnectsFirst() throws Exception {
        blockSending(FRAME);
        rejectLikeSpring();
        assertThat(timers()).isEqualTo(1);

        ErrorThenCloseSession.connectionClosed(socket);

        assertThat(timers()).isZero();
        Thread.sleep(LIMIT_MS + 100);
        assertThat(events).isEmpty();
    }

    @Test
    void queuedCloseIsRemovedWhenTheClientDisconnectsFirst() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        closer.reserve(Duration.ZERO, () -> awaitQuietly(busy)); // 종료 스레드가 다른 연결에 묶여 있다
        blockSending(FRAME);
        rejectLikeSpring();
        await(() -> closer.waiting() == 1);

        ErrorThenCloseSession.connectionClosed(socket);

        assertThat(closer.waiting()).isZero();
        busy.countDown();
        assertThat(events).isEmpty();
    }

    @Test
    void sendingThreadClosesAfterTheDeadlineEvenIfTheCloserIsStuck() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        closer.reserve(Duration.ZERO, () -> awaitQuietly(busy));
        CompletableFuture<Void> sending = blockSending(FRAME);
        rejectLikeSpring();
        await(() -> closer.waiting() == 1);
        Thread.sleep(100); // 타이머는 마감 확인과 다른 시계를 써서 조금 먼저 울릴 수 있다
        assertThat(events).isEmpty();

        gate.countDown(); // 막힌 쓰기가 끝났다
        sending.get(5, TimeUnit.SECONDS);

        assertThat(events).containsExactly("MESSAGE", "close 4500");
        assertThat(closer.waiting()).isZero();
        busy.countDown();
    }

    @Test
    void sendingThreadClosesWhenTheBlockedWriteFailsAndTheCloserIsStuck() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        closer.reserve(Duration.ZERO, () -> awaitQuietly(busy));
        willAnswer(call -> {
            entered.countDown();
            gate.await(20, TimeUnit.SECONDS);
            throw new IOException("Tomcat 전송 제한");
        }).given(socket).sendMessage(any());
        CompletableFuture<Void> sending = blockSending(FRAME);
        rejectLikeSpring();
        await(() -> closer.waiting() == 1);

        gate.countDown();
        catchThrowable(() -> sending.get(5, TimeUnit.SECONDS));

        assertThat(events).containsExactly("close 4500");
        busy.countDown();
    }

    @Test
    void sendingThreadClosesAfterTheCloserGaveUp() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        ChatSessionCloser full = new ChatSessionCloser(scheduler, new ChatLimitWarnings(Clock.systemUTC()), 1, 1,
                Duration.ofMillis(1));
        try {
            full.reserve(Duration.ZERO, () -> awaitQuietly(busy));
            Thread.sleep(200);
            full.reserve(Duration.ZERO, () -> { }); // 대기열을 채운다
            await(() -> full.waiting() == 1);
            session = ErrorThenCloseSession.decorate(socket, LIMIT_MS, 200, full);
            CompletableFuture<Void> sending = blockSending(FRAME);
            rejectLikeSpring();
            awaitNoTimerFor(Duration.ofMillis(300)); // 재시도를 모두 썼다
            assertThat(events).isEmpty();

            gate.countDown();
            sending.get(5, TimeUnit.SECONDS);

            assertThat(events).containsExactly("MESSAGE", "close 4500");
            assertThat(timers()).isZero();
            assertThat(full.waiting()).as("채워 둔 작업만 남는다").isEqualTo(1);
        } finally {
            busy.countDown();
            full.destroy();
        }
    }

    @Test
    void errorThrownByTheWriteAlsoCountsAsAFailedWrite() throws Exception {
        willAnswer(call -> {
            throw new OutOfMemoryError("x");
        }).given(socket).sendMessage(any());
        catchThrowable(() -> session.sendMessage(FRAME));

        catchThrowable(this::rejectLikeSpring);

        assertThat(events).containsExactly("close 4500");
        assertThat(timers()).isZero();
        verify(socket, times(1)).sendMessage(any());
    }

    @Test
    void originalWriteErrorIsKeptEvenIfTheCloseAlsoFails() throws Exception {
        for (Throwable closeFailure : List.of(new IOException("close"), new IllegalStateException("close"),
                new StackOverflowError("close"))) {
            OutOfMemoryError original = new OutOfMemoryError("write");
            willAnswer(call -> {
                throw original;
            }).given(socket).sendMessage(any());
            willAnswer(call -> {
                events.add("close " + call.<CloseStatus>getArgument(0).getCode());
                throw closeFailure;
            }).given(socket).close(any());
            events.clear();
            session = ErrorThenCloseSession.decorate(socket, LIMIT_MS, 200, closer);

            assertThat(catchThrowable(() -> session.sendMessage(ERROR))).as("종료 실패 " + closeFailure).isSameAs(original);

            assertThat(events).containsExactly("close 4500"); // 종료는 시도했다
            assertThat(timers()).isZero();
        }
    }

    @Test
    void otherClosesAreNotDelayed() throws Exception {
        blockSending(FRAME);
        rejectLikeSpring();

        session.close(CloseStatus.GOING_AWAY); // 서버 종료

        assertThat(events).containsExactly("close 1001");
        assertThat(timers()).isZero();
    }

    @Test
    void onlyDisconnectIsHandledAfterTheRejection() throws Exception {
        ClosingSessionFilter filter = new ClosingSessionFilter();
        MessageChannel channel = mock(MessageChannel.class);
        MessageHandler handler = mock(MessageHandler.class);
        Message<?> queued = message(SimpMessageType.MESSAGE);
        assertThat(filter.preSend(queued, channel)).isSameAs(queued);
        assertThat(filter.beforeHandle(queued, channel, handler)).isSameAs(queued);
        blockSending(FRAME);

        rejectLikeSpring();

        assertThat(filter.beforeHandle(queued, channel, handler)).as("대기열에 있던 요청").isNull();
        for (SimpMessageType type : List.of(SimpMessageType.MESSAGE, SimpMessageType.SUBSCRIBE,
                SimpMessageType.UNSUBSCRIBE, SimpMessageType.HEARTBEAT)) {
            assertThat(filter.preSend(message(type), channel)).as("새 요청 " + type).isNull();
        }
        Message<?> disconnect = message(SimpMessageType.DISCONNECT);
        assertThat(filter.preSend(disconnect, channel)).isSameAs(disconnect);
        assertThat(filter.beforeHandle(disconnect, channel, handler)).isSameAs(disconnect);
    }

    /** Spring은 ERROR를 보내자마자 1002로 닫는다. */
    private void rejectLikeSpring() throws IOException {
        try {
            session.sendMessage(ERROR);
        } finally {
            session.close(CloseStatus.PROTOCOL_ERROR);
        }
    }

    private CompletableFuture<Void> blockSending(TextMessage message) throws Exception {
        blockedPayload = message.getPayload();
        entered = new CountDownLatch(1);
        gate = new CountDownLatch(1);
        CompletableFuture<Void> sending = async(() -> session.sendMessage(message));
        assertThat(entered.await(5, TimeUnit.SECONDS)).as("앞 전송 시작").isTrue();
        return sending;
    }

    /** 앞 프레임이 한도의 절반을 쓰고 끝나, ERROR의 쓰기가 막힌 채로 시작한다. */
    private void letTheErrorStartAfterHalfTheLimit(long requested) throws Exception {
        CountDownLatch preceding = gate;
        entered = new CountDownLatch(1);
        gate = new CountDownLatch(1);
        blockedPayload = ERROR.getPayload();
        await(() -> elapsed(requested, SHARED_LIMIT_MS / 2));
        preceding.countDown();
        assertThat(entered.await(5, TimeUnit.SECONDS)).as("ERROR 쓰기 시작").isTrue();
    }

    private static boolean elapsed(long since, int millis) {
        return System.nanoTime() - since >= TimeUnit.MILLISECONDS.toNanos(millis);
    }

    /** 하나뿐인 종료 스레드를 다른 연결에 묶어, 마감 종료가 대기열에서 기다리게 한다. */
    private CountDownLatch occupyCloser() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch busy = new CountDownLatch(1);
        closer.reserve(Duration.ZERO, () -> {
            started.countDown();
            awaitQuietly(busy);
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).as("종료 스레드 점유").isTrue();
        return busy;
    }

    private static boolean closerWaitsForTheRight() {
        return Thread.getAllStackTraces().entrySet().stream()
                .filter(entry -> entry.getKey().getName().startsWith("chat-session-closer-"))
                .filter(entry -> entry.getKey().getState() == Thread.State.BLOCKED)
                .flatMap(entry -> Arrays.stream(entry.getValue()))
                .anyMatch(frame -> frame.getClassName().equals(ErrorThenCloseSession.class.getName())
                        && frame.getMethodName().equals("end"));
    }

    private void assertNothingLeft() {
        assertThat(timers()).as("남은 타이머").isZero();
        assertThat(closer.waiting()).as("대기 중인 종료").isZero();
    }

    private interface Sending {
        void run() throws Exception;
    }

    private static CompletableFuture<Void> async(Sending sending) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                sending.run();
                result.complete(null);
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private Message<?> message(SimpMessageType type) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(type);
        headers.setSessionAttributes(attributes);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    private int timers() {
        return scheduler.getScheduledThreadPoolExecutor().getQueue().size();
    }

    /** 재시도하는 동안에는 타이머가 큐에서 잠깐 빠지므로 한동안 계속 비어 있어야 끝난 것으로 본다. */
    private void awaitNoTimerFor(Duration quiet) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        long since = System.nanoTime();
        while (System.nanoTime() - since < quiet.toNanos()) {
            assertThat(System.nanoTime()).as("재시도 종료").isLessThan(limit);
            if (timers() > 0) {
                since = System.nanoTime();
            }
            Thread.sleep(1);
        }
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("대기 시간").isLessThan(limit);
            Thread.sleep(2);
        }
    }
}
