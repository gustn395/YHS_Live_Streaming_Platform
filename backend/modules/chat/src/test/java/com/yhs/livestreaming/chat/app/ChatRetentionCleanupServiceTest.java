package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService.Outcome;
import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService.Result;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * CH-T028·CH-T029(흐름 몫): 묶음별 트랜잭션, 기준 시각 고정, 재시도 횟수와 초기화, 대기 위치, 종료 취소(CH-D051·CH-D052). 실제 삭제 SQL은
 * {@code ChatRetentionCleanupPersistenceTest}가 확인한다.
 */
@ExtendWith(OutputCaptureExtension.class)
class ChatRetentionCleanupServiceTest {

    private static final Instant START = Instant.parse("2026-12-16T19:00:00.123456789Z");
    private static final Instant CUTOFF = Instant.parse("2026-11-16T19:00:00.123456Z");
    private static final int FAIL = -1;

    private final List<String> events = new ArrayList<>();
    private final List<Instant> cutoffs = new ArrayList<>();
    private final Deque<Integer> script = new ArrayDeque<>();
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private Duration retryInterval = Duration.ofSeconds(7);
    private Runnable duringWait = () -> { };
    private Runnable duringDelete = () -> { };

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    /** 읽을 때마다 1시간씩 나아가는 시계. 기준 시각을 다시 계산하면 값이 달라져 드러난다. */
    private static final class MovingClock extends Clock {
        private Instant next = START;

        @Override
        public Instant instant() {
            Instant now = next;
            next = next.plus(Duration.ofHours(1));
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** 묶음마다 {@code outcomes}를 하나씩 쓴다. {@link #FAIL}이면 실패, 아니면 지운 건수다. 다 쓰면 호출 자체가 실패한다. */
    private Result run(int maxRetries, int... outcomes) {
        for (int outcome : outcomes) {
            script.add(outcome);
        }
        when(messages.deleteExpired(any(), anyInt())).thenAnswer(call -> {
            cutoffs.add(call.getArgument(0));
            events.add("delete " + call.getArgument(1));
            duringDelete.run();
            int outcome = script.remove();
            if (outcome == FAIL) {
                throw new IllegalStateException("비밀 본문");
            }
            return outcome;
        });
        return service(maxRetries, new RecordingTransactionManager(events)).cleanup();
    }

    private ChatRetentionCleanupService service(int maxRetries, PlatformTransactionManager transactions) {
        return new ChatRetentionCleanupService(messages, new ChatRetentionProperties(null),
                new ChatRetentionCleanupProperties(true, null, 10, retryInterval, maxRetries), transactions,
                new MovingClock(), ChatRetentionCleanupService.BATCH_TIMEOUT, (millis, nanos) -> {
                    events.add("wait " + Duration.ofMillis(millis).plusNanos(nanos));
                    duringWait.run();
                    if (Thread.interrupted()) { // Thread.sleep과 같이 중단 표시를 지우고 던진다
                        throw new InterruptedException();
                    }
                });
    }

    private long attempts() {
        return events.stream().filter(event -> event.startsWith("delete")).count();
    }

    private long waits() {
        return events.stream().filter(event -> event.startsWith("wait")).count();
    }

    /** 허용된 간격이면 밀리초 미만도 버리지 않고 넘긴다. 실제로 쉬는 시간은 OS에 달려 있어 재지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"PT0.000000001S", "PT0.0015S", "PT1.000000001S", "PT1M", "PT1H"})
    void configuredIntervalReachesTheWaitWithoutLosingPrecision(Duration interval) {
        retryInterval = interval;

        run(1, FAIL, 0);

        assertThat(events).containsOnlyOnce("wait " + interval);
    }

    @Test
    void eachBatchHasItsOwnTransactionUntilNothingIsLeft() {
        Result result = run(3, 10, 4, 0); // 묶음보다 적게 지워도 0건이 될 때까지 이어 간다

        assertThat(result).isEqualTo(new Result(14, Outcome.COMPLETED));
        assertThat(events).containsExactly("begin", "delete 10", "commit", "begin", "delete 10", "commit", "begin",
                "delete 10", "commit");
    }

    @Test
    void cutoffIsFixedAcrossBatchesAndRetries() {
        run(3, 10, FAIL, 10, FAIL, FAIL, 0);

        assertThat(cutoffs).hasSize(6).containsOnly(CUTOFF);
    }

    @Test
    void waitsOutsideTheTransactionBeforeRetrying() {
        Result result = run(3, FAIL, 2, 0);

        assertThat(result).isEqualTo(new Result(2, Outcome.COMPLETED));
        assertThat(events).startsWith("begin", "delete 10", "rollback", "wait PT7S", "begin", "delete 10", "commit");
    }

    @Test
    void successResetsTheRetryCount() {
        Result result = run(3, FAIL, FAIL, FAIL, 10, FAIL, FAIL, FAIL, 5, 0);

        assertThat(result).isEqualTo(new Result(15, Outcome.COMPLETED));
        assertThat(waits()).isEqualTo(6);
    }

    @Test
    void stopsAfterMaxRetriesAndKeepsCommittedCount(CapturedOutput output) {
        Result result = run(3, 10, FAIL, FAIL, FAIL, FAIL);

        assertThat(result).isEqualTo(new Result(10, Outcome.FAILED));
        assertThat(attempts()).isEqualTo(5); // 성공 1번 + 실패한 묶음의 첫 시도와 재시도 3번
        assertThat(waits()).isEqualTo(3); // 마지막 실패 뒤에는 기다리지 않는다
        assertThat(output).contains("IllegalStateException").doesNotContain("비밀 본문");
    }

    @Test
    void zeroMaxRetriesStopsAtTheFirstFailure() {
        assertThat(run(0, FAIL)).isEqualTo(new Result(0, Outcome.FAILED));
        assertThat(waits()).isZero();
    }

    @Test
    void interruptWhileWaitingCancelsRemainingRetries() {
        duringWait = () -> Thread.currentThread().interrupt();

        Result result = run(3, 10, FAIL);

        assertThat(result).isEqualTo(new Result(10, Outcome.CANCELLED));
        assertThat(attempts()).isEqualTo(2);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void interruptDuringABatchStartsNoMoreBatches() {
        duringDelete = () -> Thread.currentThread().interrupt();

        assertThat(run(3, 10)).isEqualTo(new Result(10, Outcome.CANCELLED)); // 끝난 묶음은 커밋으로 센다
        assertThat(attempts()).isOne();
    }

    @Test
    void failureCausedByInterruptIsNotRetried() {
        duringDelete = () -> Thread.currentThread().interrupt();

        assertThat(run(3, FAIL)).isEqualTo(new Result(0, Outcome.CANCELLED));
        assertThat(waits()).isZero();
    }

    @Test
    void refusesToRunInsideACallerTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service(3, new RecordingTransactionManager(events)).cleanup())
                    .isInstanceOf(IllegalTransactionStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(messages);
    }

    @Test
    void batchTransactionsUseTheThirtySecondTimeout() {
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        List<Integer> timeouts = new ArrayList<>();
        when(transactions.getTransaction(any())).thenAnswer(call -> {
            timeouts.add(((TransactionDefinition) call.getArgument(0)).getTimeout());
            return new SimpleTransactionStatus(true);
        });

        service(3, transactions).cleanup(); // 대역은 0건을 돌려준다

        assertThat(timeouts).containsExactly(30);
    }
}
