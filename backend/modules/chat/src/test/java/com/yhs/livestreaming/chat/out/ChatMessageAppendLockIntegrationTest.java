package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.chat.domain.RetryMatch;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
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
 * CH-T046(CH-D008): 같은 방송 저장 직렬화를 실제 PostgreSQL로 확인한다. 잠금은 ID 발급 전에 얻으므로, 기다리는 쪽은 시퀀스를 쓰지 않은 채
 * advisory lock에서 멈추고 먼저 커밋한 쪽의 ID가 더 작다. 서로 다른 잠금 키는 기다리지 않고, 방송 ID를 접어 키가 같아진 두 방송은
 * 데이터가 섞이지 않은 채 직렬화된다. 롤백도 잠금을 푼다. chat 키(int4 2개)는 bigint 키 공간(member 등)과 겹치지 않는다.
 *
 * <p>잠금 대기 시간 한도(운영 lock_timeout)는 CH-BE-04에서 정한다. 이 테스트는 무한 대기를 막으려고 클래스 제한 시간과 대기마다 제한
 * 시간({@value #WAIT_SECONDS}초)을 둔다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class ChatMessageAppendLockIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long WAIT_SECONDS = 10;
    private static final Instant T0 = Instant.parse("2026-12-13T09:00:00Z");
    /** member 관리 변경 고정 키와 같은 값(bigint 키 공간). member 코드는 참조하지 않고 값만 쓴다. */
    private static final long MEMBER_STYLE_BIGINT_KEY = 0x6D656D5F61646D00L;

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private ExecutorService executor;
    private final List<Long> commitOrder = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(3);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        assertThat(executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        jdbc.update("DELETE FROM chat_messages");
    }

    private static ChatMessage text(long broadcastId, String content) {
        return ChatMessage.text(broadcastId, 20L, UUID.randomUUID(), MessageContent.of(content), T0);
    }

    /** 자기 트랜잭션에서 저장하고 {@code appended}를 알린 뒤 {@code release}를 받으면 커밋(또는 롤백)한다. */
    private CompletableFuture<Long> appendAndHold(ChatMessage message, CountDownLatch appended,
                                                  CountDownLatch release, boolean rollback) {
        return CompletableFuture.supplyAsync(() -> {
            Long id = new TransactionTemplate(transactionManager).execute(status -> {
                Long saved = repository.append(message).getId();
                appended.countDown();
                await(release);
                if (rollback) {
                    status.setRollbackOnly();
                }
                return saved;
            });
            if (!rollback) {
                commitOrder.add(id);
            }
            return id;
        }, executor);
    }

    private CompletableFuture<Long> appendAsync(ChatMessage message) {
        return CompletableFuture.supplyAsync(() -> {
            Long id = new TransactionTemplate(transactionManager).execute(status -> repository.append(message).getId());
            commitOrder.add(id);
            return id;
        }, executor);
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

    private static <T> T get(CompletableFuture<T> future) throws Exception {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    private long advisoryWaiters() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted",
                Long.class);
    }

    /** 다른 세션이 advisory lock에서 기다리기 시작할 때까지 기다린다(제한 시간 있음). */
    private void awaitAdvisoryWaiter() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(WAIT_SECONDS).toNanos();
        while (advisoryWaiters() < 1) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("advisory lock 대기자가 나타나지 않았다");
            }
            Thread.sleep(20);
        }
    }

    private Long sequenceLastValue() {
        return jdbc.queryForObject(
                "SELECT pg_sequence_last_value(pg_get_serial_sequence('chat_messages', 'id')::regclass)", Long.class);
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT broadcast_id, content FROM chat_messages WHERE id = ?", id);
    }

    @Test
    void sameBroadcastWaitsBeforeIdIssuanceAndCommitsInIdOrder() throws Exception {
        CountDownLatch appended = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Long> first = appendAndHold(text(10L, "첫째"), appended, release, false);
        await(appended);

        CompletableFuture<Long> second = appendAsync(text(10L, "둘째"));
        awaitAdvisoryWaiter();
        Long issuedWhileWaiting = sequenceLastValue();
        assertThat(second).isNotDone();

        release.countDown();
        long firstId = get(first);
        long secondId = get(second);

        assertThat(issuedWhileWaiting).isEqualTo(firstId);
        assertThat(secondId).isGreaterThan(firstId);
        assertThat(commitOrder).containsExactly(firstId, secondId);
    }

    @Test
    void differentLockKeysDoNotWait() throws Exception {
        assertThat(ChatMessageLockKey.objectId(10L)).isNotEqualTo(ChatMessageLockKey.objectId(11L));
        CountDownLatch appended = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Long> holder = appendAndHold(text(10L, "방송 10"), appended, release, false);
        await(appended);

        long otherId = get(appendAsync(text(11L, "방송 11")));

        assertThat(holder).isNotDone();
        assertThat(advisoryWaiters()).isZero();
        release.countDown();
        long holderId = get(holder);
        assertThat(row(otherId)).containsEntry("broadcast_id", 11L).containsEntry("content", "방송 11");
        assertThat(row(holderId)).containsEntry("broadcast_id", 10L).containsEntry("content", "방송 10");
    }

    @Test
    void foldedKeyCollisionSerializesWithoutMixingData() throws Exception {
        long small = 4L;
        long big = (1L << 32) + 5; // 접으면 1 ^ 5 = 4
        assertThat(ChatMessageLockKey.objectId(big)).isEqualTo(ChatMessageLockKey.objectId(small));
        CountDownLatch appended = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Long> first = appendAndHold(text(small, "작은 방송"), appended, release, false);
        await(appended);

        CompletableFuture<Long> second = appendAsync(text(big, "큰 방송"));
        awaitAdvisoryWaiter();
        assertThat(second).isNotDone();

        release.countDown();
        long firstId = get(first);
        long secondId = get(second);

        assertThat(secondId).isGreaterThan(firstId);
        assertThat(row(firstId)).containsEntry("broadcast_id", small).containsEntry("content", "작은 방송");
        assertThat(row(secondId)).containsEntry("broadcast_id", big).containsEntry("content", "큰 방송");
    }

    @Test
    void rollbackReleasesLock() throws Exception {
        CountDownLatch appended = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Long> rolledBack = appendAndHold(text(10L, "롤백"), appended, release, true);
        await(appended);

        CompletableFuture<Long> waiting = appendAsync(text(10L, "남는 메시지"));
        awaitAdvisoryWaiter();

        release.countDown();
        long rolledBackId = get(rolledBack);
        long keptId = get(waiting);

        assertThat(keptId).isGreaterThan(rolledBackId);
        assertThat(jdbc.queryForList("SELECT id FROM chat_messages", Long.class)).containsExactly(keptId);
        assertThat(row(keptId)).containsEntry("content", "남는 메시지");
        assertThat(advisoryWaiters()).isZero();
    }

    /**
     * CH-D007 (2): 같은 방송·같은 멱등 키의 동시 재전송. 호출자가 "잠금 → 조회 → 판정 → 저장" 순서를 따르면 늦은 쪽은 잠금에서 기다렸다가
     * 먼저 커밋된 행을 보고 기존 메시지로 끝나며, UNIQUE 위반이 나지 않는다. 다른 방송의 같은 키는 방송 잠금이 막지 않으며 UNIQUE 위반 처리는
     * CH-BE-04에서 검증한다.
     */
    @Test
    void sameKeyRetryOnSameBroadcastReturnsExistingAfterLock() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch appended = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Long> first = lockFindAppend(key, appended, release);
        await(appended);

        CompletableFuture<Long> retry = lockFindAppend(key, new CountDownLatch(1), new CountDownLatch(0));
        awaitAdvisoryWaiter();
        assertThat(retry).isNotDone();

        release.countDown();
        long firstId = get(first);
        long retryId = get(retry);

        assertThat(retryId).isEqualTo(firstId);
        assertThat(jdbc.queryForList("SELECT id FROM chat_messages", Long.class)).containsExactly(firstId);
    }

    /** 호출자(CH-BE-04 유스케이스) 순서: 방송 잠금 → 멱등 키 조회 → 같으면 기존 ID, 다르면 예외, 없으면 저장. */
    private CompletableFuture<Long> lockFindAppend(UUID key, CountDownLatch appended, CountDownLatch release) {
        ChatMessage message = ChatMessage.text(10L, 20L, key, MessageContent.of("재전송"), T0);
        return CompletableFuture.supplyAsync(() -> new TransactionTemplate(transactionManager).execute(status -> {
            repository.lockBroadcast(10L);
            Long id = repository.findBySenderAndClientMessageId(20L, key)
                    .map(existing -> {
                        if (existing.matchRetry(10L, MessageContent.of("재전송")) != RetryMatch.SAME) {
                            throw new IllegalStateException("충돌");
                        }
                        return existing.getId();
                    })
                    .orElseGet(() -> repository.append(message).getId());
            appended.countDown();
            await(release);
            return id;
        }), executor);
    }

    @Test
    void chatLockDoesNotBlockBigintKeyLocks() throws Exception {
        CountDownLatch appended = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Long> holder = appendAndHold(text(4L, "잠금 보유"), appended, release, false);
        await(appended);

        long sameBits = ((long) ChatMessageLockKey.CLASS_ID << 32) | ChatMessageLockKey.objectId(4L);
        Boolean[] acquired = new TransactionTemplate(transactionManager).execute(status -> new Boolean[] {
                jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, sameBits),
                jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, MEMBER_STYLE_BIGINT_KEY)});

        assertThat(acquired).containsExactly(true, true);
        assertThat(holder).isNotDone();
        release.countDown();
        get(holder);
    }
}
