package com.yhs.livestreaming.chat.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.chat.app.ChatRetentionCleanupProperties;
import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.scheduling.support.SimpleTriggerContext;

/** CH-T028·CH-T029(실행 몫): 매일 04:00 서울 시각, 전용 단일 스레드, 겹침·누적 없음, 비활성화, 종료(CH-D050·CH-D052 (5)). */
class ChatRetentionCleanupRunnerTest {

    private static final long WAIT_SECONDS = 10;
    private static final String EVERY_SECOND = "* * * * * *";

    private final ChatRetentionCleanupService service = mock(ChatRetentionCleanupService.class);

    private static ChatRetentionCleanupProperties cron(String cron) {
        return new ChatRetentionCleanupProperties(null, cron, null, null, null);
    }

    private ChatRetentionCleanupRunner start() {
        ChatRetentionCleanupRunner runner = new ChatRetentionCleanupRunner(service, cron(EVERY_SECOND));
        runner.start();
        return runner;
    }

    private void whenReady(String enabled, ContextConsumer<AssertableApplicationContext> check) {
        // 설정 빈은 서비스 클래스의 @EnableConfigurationProperties가 등록한다
        new ApplicationContextRunner().withBean(ChatRetentionCleanupService.class, () -> service)
                .withPropertyValues("chat.retention.cleanup.cron=" + EVERY_SECOND)
                .withPropertyValues(enabled == null ? new String[0]
                        : new String[] {"chat.retention.cleanup.enabled=" + enabled})
                .withUserConfiguration(ChatRetentionCleanupRunner.class)
                .run(context -> {
                    context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0],
                            context.getSourceApplicationContext(), Duration.ZERO));
                    check.accept(context);
                });
    }

    /** 설정 변환이 참으로 받는 값(1·on·yes)이면 실제로도 예약한다. 켠 줄 알았는데 조용히 돌지 않는 일을 막는다. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"true", "1", "on", "yes"})
    void schedulesByDefaultAndForEveryTrueValue(String enabled) {
        whenReady(enabled, context -> verify(service, timeout(3_000).atLeastOnce()).cleanup());
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "0", "off", "no"})
    void schedulesNothingWhenDisabled(String disabled) {
        whenReady(disabled, context -> verify(service, after(1_500).never()).cleanup());
    }

    @Test
    void defaultScheduleIsFourInTheMorningInSeoul() {
        Instant justBefore = Instant.parse("2026-12-16T18:59:59Z"); // 서울 03:59:59
        Instant four = Instant.parse("2026-12-16T19:00:00Z");
        var trigger = ChatRetentionCleanupRunner.trigger(cron(null));

        assertThat(trigger.nextExecution(new SimpleTriggerContext(justBefore, justBefore, justBefore))).isEqualTo(four);
        // 이틀 넘게 걸렸거나 꺼져 있었어도 놓친 실행을 채우지 않고 끝난 뒤의 다음 04:00으로 간다
        Instant late = Instant.parse("2026-12-19T01:00:00Z");
        assertThat(trigger.nextExecution(new SimpleTriggerContext(four, four, late)))
                .isEqualTo(Instant.parse("2026-12-19T19:00:00Z"));
    }

    @Test
    void slowRunIsNeitherOverlappedNorQueued() throws Exception {
        List<Long> starts = new CopyOnWriteArrayList<>();
        List<String> threads = new CopyOnWriteArrayList<>();
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch three = new CountDownLatch(3);
        when(service.cleanup()).thenAnswer(call -> {
            starts.add(System.currentTimeMillis() / 1000);
            threads.add(Thread.currentThread().getName());
            first.countDown();
            three.countDown();
            release.await(WAIT_SECONDS, TimeUnit.SECONDS);
            return null;
        });
        ChatRetentionCleanupRunner runner = start();
        runner.start(); // 이벤트가 다시 와도 하나만 돈다
        try {
            assertThat(first.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(3_200); // 실행 시각이 세 번 지나가게 둔다
            assertThat(starts).hasSize(1);
            release.countDown();

            assertThat(three.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            // 밀린 실행이 쌓였다면 둘째와 셋째가 같은 초에 이어진다. 시작이 늦어져도 다음 실행은 다음 초라 이 비교는 흔들리지 않는다
            assertThat(starts.get(2)).isGreaterThan(starts.get(1));
            assertThat(threads).containsOnly("chat-retention-1");
        } finally {
            runner.stop();
        }
    }

    @Test
    void unexpectedExceptionDoesNotStopLaterRuns() throws Exception {
        CountDownLatch runs = new CountDownLatch(2);
        when(service.cleanup()).thenAnswer(call -> {
            runs.countDown();
            throw new IllegalStateException("boom");
        });
        ChatRetentionCleanupRunner runner = start();
        try {
            assertThat(runs.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        } finally {
            runner.stop();
        }
    }

    /** 컨텍스트가 준비되면 예약하고, 닫히면 대기 중인 작업을 중단시켜 5초를 다 쓰지 않고 끝난다. */
    @Test
    void contextCloseInterruptsAWaitingRun() {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch exited = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        long[] closing = new long[1];
        when(service.cleanup()).thenAnswer(call -> {
            entered.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException ex) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            } finally {
                exited.countDown();
            }
            return null;
        });

        whenReady(null, context -> {
            assertThat(entered.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            closing[0] = System.nanoTime();
        });

        assertThat(exited.getCount()).isZero();
        assertThat(interrupted).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - closing[0])).isLessThan(Duration.ofSeconds(4));
    }
}
