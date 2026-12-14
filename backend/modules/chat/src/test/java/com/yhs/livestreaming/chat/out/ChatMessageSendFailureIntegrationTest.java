package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.app.ChatMessageIdConflictException;
import com.yhs.livestreaming.chat.app.ChatMessageLockTimeoutException;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 저장 실패 변환을 실제 PostgreSQL로 확인한다(CH-D021·CH-D022 (3), CH-T049·CH-T016 저장소 몫).
 *
 * <ul>
 *   <li>잠금 대기 한도: 다른 트랜잭션이 같은 방송 잠금을 쥐고 있으면 한도({@code chat.message.lock-timeout}=300ms) 뒤 SQLSTATE 55P03이
 *       {@link ChatMessageLockTimeoutException}이 된다. 잠금이 풀린 뒤 같은 키는 정상 저장된다.</li>
 *   <li>INSERT 중 대기: 다른 방송(다른 잠금)에서 같은 멱등 키를 아직 커밋하지 않은 트랜잭션이 있으면 UNIQUE 인덱스에서 기다리고, 한도를 넘으면
 *       역시 잠금 초과다(DQ2 조건: append 중 55P03).</li>
 *   <li>UNIQUE 위반: 멱등 키 제약({@code uk_chat_messages_sender_client_message})만 {@link ChatMessageIdConflictException}이고, 다른 제약
 *       위반은 바꾸지 않는다.</li>
 * </ul>
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "chat.message.lock-timeout=300ms"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class ChatMessageSendFailureIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long WAIT_SECONDS = 10;
    private static final Instant T0 = Instant.parse("2026-12-14T09:00:00Z");
    private static final long SENDER = 20L;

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

    private static ChatMessage text(long broadcastId, UUID key, String content) {
        return ChatMessage.text(broadcastId, SENDER, key, MessageContent.of(content), T0);
    }

    private <T> T inTransaction(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    /** 다른 스레드의 트랜잭션에서 {@code work}를 하고 {@code held}를 알린 뒤 {@code release}까지 커밋하지 않는다. */
    private CompletableFuture<Void> holdInTransaction(Runnable work, CountDownLatch held, CountDownLatch release) {
        return CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            work.run();
            held.countDown();
            await(release);
        }), executor);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("대기 제한 시간 초과");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private long count() {
        return jdbc.queryForObject("SELECT count(*) FROM chat_messages", Long.class);
    }

    @Test
    void lockWaitBeyondLimitIsLockTimeoutAndRetryAfterReleaseSaves() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = holdInTransaction(() -> repository.lockBroadcast(10L), held, release);
        await(held);
        UUID key = UUID.randomUUID();

        assertThatThrownBy(() -> inTransaction(() -> {
            repository.lockBroadcast(10L);
            return repository.append(text(10L, key, "기다림"));
        })).isInstanceOf(ChatMessageLockTimeoutException.class);
        assertThat(count()).isZero();

        release.countDown();
        holder.get(WAIT_SECONDS, TimeUnit.SECONDS);
        Long saved = inTransaction(() -> {
            repository.lockBroadcast(10L);
            return repository.append(text(10L, key, "기다림")).getId();
        });
        assertThat(saved).isNotNull();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void lockTimeoutIsTransactionLocal() {
        String outside = jdbc.queryForObject("SHOW lock_timeout", String.class);
        String inside = inTransaction(() -> {
            repository.lockBroadcast(10L);
            return jdbc.queryForObject("SHOW lock_timeout", String.class);
        });

        assertThat(inside).isEqualTo("300ms");
        assertThat(outside).isNotEqualTo("300ms");
    }

    @Test
    void waitingOnUncommittedSameKeyInsertBeyondLimitIsLockTimeout() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = holdInTransaction(() -> repository.append(text(10L, key, "먼저")), held,
                release);
        await(held);

        assertThatThrownBy(() -> inTransaction(() -> repository.append(text(11L, key, "먼저"))))
                .isInstanceOf(ChatMessageLockTimeoutException.class);

        release.countDown();
        holder.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void idempotencyKeyUniqueViolationIsConflictAndRollsBack() {
        UUID key = UUID.randomUUID();
        inTransaction(() -> repository.append(text(10L, key, "원본")));

        assertThatThrownBy(() -> inTransaction(() -> repository.append(text(11L, key, "다른 방송"))))
                .isInstanceOf(ChatMessageIdConflictException.class);
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void otherConstraintViolationIsNotConvertedToConflict() {
        jdbc.execute("ALTER TABLE chat_messages ADD CONSTRAINT ck_test_chat_no_boom CHECK (content <> 'boom')");
        try {
            assertThatThrownBy(() -> inTransaction(() -> repository.append(text(10L, UUID.randomUUID(), "boom"))))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .isNotInstanceOf(ChatMessageIdConflictException.class);
        } finally {
            jdbc.execute("ALTER TABLE chat_messages DROP CONSTRAINT ck_test_chat_no_boom");
        }
    }
}
