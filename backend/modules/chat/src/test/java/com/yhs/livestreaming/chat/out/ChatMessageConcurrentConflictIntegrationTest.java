package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.app.ChatMessageIdConflictException;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CH-T016(CH-W05 저장소 몫, CH-D022 (3)): 다른 방송으로 같은 멱등 키가 동시에 올 때. 늦은 INSERT는 먼저 들어간(아직 커밋하지 않은) 행의
 * UNIQUE 인덱스에서 기다리고, 먼저 쪽이 커밋되면 23505로 끝난다. 이 경로가 {@link ChatMessageIdConflictException}이 되는지 본다.
 * 늦은 쪽이 실제로 대기 중인지는 {@code pg_stat_activity}의 Lock 대기로 확인한 뒤 먼저 쪽을 커밋한다(시간 지연에 기대지 않는다). 잠금 대기
 * 한도는 대기 확인보다 충분히 길게 둔다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "chat.message.lock-timeout=30s"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class ChatMessageConcurrentConflictIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long WAIT_SECONDS = 10;
    private static final Instant T0 = Instant.parse("2026-12-14T09:00:00Z");

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        assertThat(executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        jdbc.update("DELETE FROM chat_messages");
    }

    @Test
    void lateInsertOfSameKeyOnOtherBroadcastBecomesConflictWhenFirstCommits() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch firstInserted = new CountDownLatch(1);
        CountDownLatch commitFirst = new CountDownLatch(1);
        CompletableFuture<Void> first = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    repository.append(text(10L, key));
                    firstInserted.countDown();
                    await(commitFirst);
                }), executor);
        await(firstInserted);
        long waitersBefore = lockWaiters();

        CompletableFuture<Void> late = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                        repository.append(text(11L, key))), executor);
        awaitLockWaiters(waitersBefore + 1);
        commitFirst.countDown();
        first.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(late).failsWithin(WAIT_SECONDS, TimeUnit.SECONDS)
                .withThrowableThat().havingCause().isInstanceOf(ChatMessageIdConflictException.class);
        assertThat(jdbc.queryForObject("SELECT broadcast_id FROM chat_messages", Long.class)).isEqualTo(10L);
    }

    private static ChatMessage text(long broadcastId, UUID key) {
        return ChatMessage.text(broadcastId, 20L, key, MessageContent.of("동시"), T0);
    }

    private long lockWaiters() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Long.class);
    }

    private void awaitLockWaiters(long expected) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < limit) {
            if (lockWaiters() >= expected) {
                return;
            }
            Thread.sleep(10); // 상태 확인 간격일 뿐 순서는 대기 확인으로 정한다
        }
        throw new IllegalStateException("UNIQUE 인덱스 대기 확인 제한 시간 초과");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("대기 제한 시간 초과");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }
}
