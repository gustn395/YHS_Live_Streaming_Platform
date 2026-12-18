package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chatload.LoadRun.Spec;
import chatload.LoadRun.Usage;
import chatload.RunJudge.Result;
import chatload.RunJudge.Verdict;
import java.lang.reflect.Proxy;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 대상 SEND와 수집 마감(CH-D058 (2)). 연결 2개, 초당 10건, 본 측정 10초, 수집 2초: 예정 100건. */
class LoadRunTest {

    private static final long SECOND = 1_000_000_000L;
    private static final int MESSAGES = 100;

    private final LoadRun run = new LoadRun(new Spec(2, 10, 0, 1, 10, 2));
    private final StompConnection[] connections = {new StompConnection(0, run), new StompConnection(1, run)};
    private final long start = System.nanoTime() - 60 * SECOND;
    private final long deadline = start + 12 * SECOND;
    private final int[] stored = new int[MESSAGES];

    private void startAll() {
        Arrays.fill(stored, 1);
        run.begin(start);
        for (int i = 0; i < MESSAGES; i++) {
            run.started(i, dueAt(i), dueAt(i));
        }
    }

    private long dueAt(int message) {
        return start + message * SECOND / 10;
    }

    private void receive(int connection, int message, long nanos) {
        run.message(connections[connection], "MESSAGE\n\n{\"type\":\"CHAT_MESSAGE\",\"data\":{\"messageId\":"
                + (1_000 + message) + ",\"content\":\"[m-" + message + "] x\"}}\0", nanos);
    }

    private void receiveAllExcept(int connection, int message) {
        for (int c = 0; c < 2; c++) {
            for (int m = 0; m < MESSAGES; m++) {
                if (c != connection || m != message) {
                    receive(c, m, dueAt(m) + 1_000_000);
                }
            }
        }
    }

    @Test
    void firstReceiptAfterTheCollectionDeadlineStaysMissing() {
        startAll();
        receiveAllExcept(0, 5);
        receive(0, 5, deadline + 1);

        Verdict verdict = run.judge(stored, 2).verdict();

        assertThat(verdict.deliveryMissing()).isEqualTo(1);
        assertThat(verdict.received()).isEqualTo(199);
        assertThat(verdict.result()).isEqualTo(Result.CONSISTENCY_FAILED);
        assertThat(run.judge(stored, 2).maxNanos()).isEqualTo(1_000_000); // 지연에도 들어가지 않는다
    }

    @Test
    void receiptAtTheCollectionDeadlineCounts() {
        startAll();
        receiveAllExcept(0, 5);
        receive(0, 5, deadline);

        assertThat(run.judge(stored, 2).verdict().deliveryMissing()).isZero();
    }

    @Test
    void sendThatStartedAfterTheWindowIsNotATargetAndIsReported() {
        Arrays.fill(stored, 1);
        run.begin(start);
        for (int i = 0; i < MESSAGES - 2; i++) {
            run.started(i, dueAt(i), dueAt(i));
        }
        run.started(98, dueAt(98), start + 10 * SECOND); // 앞 전송에 밀려 구간 밖에서 시작했다
        stored[99] = 0; // 끝내 시작하지 못했다
        for (int c = 0; c < 2; c++) {
            for (int m = 0; m < 99; m++) {
                receive(c, m, start + 10 * SECOND + 1);
            }
        }

        Verdict verdict = run.judge(stored, 2).verdict();

        assertThat(verdict.sends()).isEqualTo(98);
        assertThat(verdict.notStarted()).isEqualTo(2);
        assertThat(verdict.expectedAll()).isEqualTo(196);
        assertThat(verdict.received()).isEqualTo(196);
        assertThat(verdict.storageMissing()).isZero();
        assertThat(verdict.targetReached()).isFalse();
        assertThat(verdict.result()).isEqualTo(Result.TARGET_NOT_REACHED);
    }

    @Test
    void failureAfterTheCollectionDeadlineIsNotPartOfTheRun() {
        run.begin(System.nanoTime());
        run.failure(connections[0], true, "close");
        run.failure(connections[0], false, "error");
        assertThat(run.judge(stored, 2).disconnects()).isEqualTo(1);
        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);

        run.begin(start); // 마감이 이미 지났다
        run.failure(connections[1], true, "close");
        run.failure(connections[1], false, "error");
        assertThat(run.judge(stored, 2).disconnects()).isEqualTo(1);
        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);
    }

    private void personalError(UUID id, long nanos) {
        run.message(connections[0], "MESSAGE\ndestination:/user/queue/errors\n\n{\"code\":\"X\",\"clientMessageId\":"
                + (id == null ? "null" : "\"" + id + "\"") + "}\0", nanos);
    }

    @Test
    void personalErrorBelongsToTheSendItAnswersAndNotToWhenItArrived() {
        UUID warmup = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        UUID outside = UUID.randomUUID();
        run.sent(warmup, LoadRun.WARMUP_MESSAGE);
        run.sent(target, 0);
        run.sent(outside, 1);
        run.begin(start);
        run.started(0, start, start);
        run.started(1, start, start + 10 * SECOND);

        personalError(warmup, start + 1);
        assertThat(run.judge(stored, 2).errors()).isZero();
        assertThat(run.judge(stored, 2).warmupErrors()).isEqualTo(1);
        personalError(outside, deadline);
        assertThat(run.judge(stored, 2).errors()).isZero();
        personalError(target, deadline);
        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);

        personalError(null, deadline);
        personalError(UUID.randomUUID(), deadline); // 보낸 적 없는 식별자
        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);
        assertThat(run.judge(stored, 2).unidentifiedErrors()).isEqualTo(2);

        personalError(target, deadline + 1);
        personalError(null, deadline + 1);
        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);
        assertThat(run.judge(stored, 2).unidentifiedErrors()).isEqualTo(2);
    }

    /** 처리하는 도중에 멈춰 있는 프레임. */
    private static final class HeldFrame implements CharSequence {

        private final String text;
        private final CountDownLatch reading = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        private HeldFrame(String text) {
            this.text = text;
        }

        @Override
        public int length() {
            reading.countDown();
            try {
                release.await();
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
            return text.length();
        }

        @Override
        public char charAt(int index) {
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int from, int to) {
            return text.subSequence(from, to);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    @Test
    void verdictWaitsForAReceiptThatArrivedBeforeTheDeadlineButIsStillBeingProcessed() throws Exception {
        WebSocket socket = (WebSocket) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {WebSocket.class}, (proxy, method, arguments) -> null);
        long begin = System.nanoTime() - 11 * SECOND; // 마감까지 1초 남았다
        run.begin(begin);
        run.started(0, begin, begin);
        HeldFrame frame = new HeldFrame("MESSAGE\n\n{\"data\":{\"messageId\":1000,\"content\":\"[m-0] x\"}}\0");
        CompletableFuture<Void> receiving = CompletableFuture.runAsync(() -> connections[0].onText(socket, frame, true));
        assertThat(frame.reading.await(900, TimeUnit.MILLISECONDS)).isTrue();

        CompletableFuture<Long> received = CompletableFuture.supplyAsync(() -> {
            try {
                run.finishCollecting(List.of(connections));
                return run.judge(stored, 2).verdict().received();
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
        });
        assertThatThrownBy(() -> received.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
        frame.release.countDown();

        assertThat(received.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        receiving.join();
    }

    @Test
    void runThatWouldOutliveItsAccessTokensIsRefused() {
        Instant now = Instant.parse("2026-12-17T00:00:00Z");
        long needed = new Spec(2, 10, 0, 60, 180, 10).secondsWithTokens();
        assertThat(needed).isGreaterThanOrEqualTo(250);

        assertThatCode(() -> LoadSession.requireTokens(now.plusSeconds(needed), now, needed)).doesNotThrowAnyException();
        assertThatThrownBy(() -> LoadSession.requireTokens(now.plusSeconds(needed - 1), now, needed))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Access Token");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1000,5,1,1,1,0,0,1,0,0", "1000,5,1,1,1,0,0,1,0,0 1000,9,1,1,1,0,0,1,0,0",
            "9999999,5,1,1,1,0,0,1,0,0"})
    void tooFewResourceSamplesOnlyMakeTheResourceValuesUnavailable(String samples) {
        assertThat(Usage.of(samples, 1_000, 10)).isEqualTo(Usage.UNAVAILABLE);
    }

    @Test
    void resourceUsageIsTheDifferenceOverTheWindow() {
        assertThat(Usage.of("1000,500,10,0,5,1,2,30,7,24 3000,2500,20,0,9,3,1,40,8,6 99999,9,9,9,9,9,9,9,99,99",
                1_000, 10))
                .isEqualTo(new Usage(1.0, 20, 4, 3, 2, 40, 8, 24));
    }

    @Test
    void sendersNeverOutnumberTheConnections() {
        assertThat(Spec.parse("30x10@0", 60, 180, 10).senders()).isEqualTo(30);
        assertThat(Spec.parse("1000x20@1024", 60, 180, 10)).isEqualTo(new Spec(1000, 20, 1024, 60, 180, 10));
        assertThat(Spec.parse("1000x20@1024", 60, 180, 10).senders()).isEqualTo(100);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1000", "1000x20", "1000x20@", "ax20@0", "0x20@0", "10x0@0", "10x20@-1", "10x20@0@0"})
    void malformedRunIsRejected(String run) {
        assertThatThrownBy(() -> Spec.parse(run, 60, 180, 10)).isInstanceOf(IllegalArgumentException.class);
    }
}
