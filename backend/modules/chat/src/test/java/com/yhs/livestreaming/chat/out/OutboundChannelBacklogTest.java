package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.app.ChatOutboundProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** CH-T052 (6)의 기동 검증 몫: 읽는 실행기가 실제 outbound 채널의 실행기이고 상한이 설정과 같은지 확인한다. */
class OutboundChannelBacklogTest {

    private static final ChatOutboundProperties PROPERTIES = new ChatOutboundProperties(1, 3, null);

    private final List<ThreadPoolTaskExecutor> executors = new ArrayList<>();

    private ThreadPoolTaskExecutor executor(int core, int max, int capacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(core);
        executor.setMaxPoolSize(max);
        executor.setQueueCapacity(capacity);
        executor.initialize();
        executors.add(executor);
        return executor;
    }

    @AfterEach
    void shutdown() {
        executors.forEach(ThreadPoolTaskExecutor::shutdown);
    }

    private static OutboundChannelBacklog backlog(ThreadPoolTaskExecutor watched, ThreadPoolTaskExecutor used) {
        return new OutboundChannelBacklog(watched, new ExecutorSubscribableChannel(used), PROPERTIES);
    }

    @Test
    void countsWaitingTasksOnly() throws Exception {
        ThreadPoolTaskExecutor executor = executor(1, 1, 3);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            executor.execute(() -> {
                running.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(running.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(backlog(executor, executor).pendingDeliveries()).isZero();

            executor.execute(() -> { });
            executor.execute(() -> { });

            assertThat(backlog(executor, executor).pendingDeliveries()).isEqualTo(2);
        } finally {
            release.countDown();
        }
    }

    @Test
    void acceptsTheConfiguredExecutor() {
        ThreadPoolTaskExecutor executor = executor(2, 2, 3);
        assertThatCode(backlog(executor, executor)::afterSingletonsInstantiated).doesNotThrowAnyException();
    }

    @Test
    void failsWhenTheChannelUsesAnotherExecutor() { // 설정이 같아도 읽는 대상이 다르면 과부하를 보지 못한다
        assertThatThrownBy(backlog(executor(2, 2, 3), executor(2, 2, 3))::afterSingletonsInstantiated)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failsWhenQueueCapacityDiffers() {
        ThreadPoolTaskExecutor executor = executor(2, 2, Integer.MAX_VALUE);
        assertThatThrownBy(backlog(executor, executor)::afterSingletonsInstantiated)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void failsWhenThreadsCanGrowPastCore() { // 대기열이 차면 스레드가 늘어난다
        ThreadPoolTaskExecutor executor = executor(2, 3, 3);
        assertThatThrownBy(backlog(executor, executor)::afterSingletonsInstantiated)
                .isInstanceOf(IllegalStateException.class);
    }
}
