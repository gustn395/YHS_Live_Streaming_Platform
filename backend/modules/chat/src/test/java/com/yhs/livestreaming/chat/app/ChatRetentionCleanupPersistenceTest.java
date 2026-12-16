package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService.Outcome;
import com.yhs.livestreaming.chat.app.ChatRetentionCleanupService.Result;
import com.yhs.livestreaming.chat.out.ChatMessageRepositoryAdapter;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
 * CH-T028·CH-T029·CH-T003(CH-W11 몫): 만료 삭제를 실제 PostgreSQL에서 확인한다. 실패는 대역이 아니라 다른 연결이 잡은 행 잠금과 짧은 묶음
 * 제한 시간으로 만든다. 잠금 연결은 커넥션 풀 밖에서 열어 풀 사용량 확인에 섞이지 않게 한다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class ChatRetentionCleanupPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2026-12-16T19:00:00Z");
    private static final Instant CUTOFF = NOW.minus(30, ChronoUnit.DAYS);
    private static final Instant OLD = CUTOFF.minus(1, ChronoUnit.DAYS);
    private static final Duration SHORT = Duration.ofSeconds(1);

    @Autowired
    private ChatMessageRepository messages;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private PlatformTransactionManager transactions;

    private final List<Connection> locks = new ArrayList<>();

    @AfterEach
    void cleanUp() throws SQLException {
        releaseLocks();
        jdbc.update("DELETE FROM chat_messages");
    }

    private long message(Instant createdAt) {
        return jdbc.queryForObject("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, "
                + "content, created_at) VALUES (10, 20, ?, 'TEXT', '본문', ?) RETURNING id", Long.class,
                UUID.randomUUID(), Timestamp.from(createdAt));
    }

    private List<Long> remaining() {
        return jdbc.queryForList("SELECT id FROM chat_messages ORDER BY id", Long.class);
    }

    private int deleteExpired(int limit) {
        return new TransactionTemplate(transactions).execute(status -> messages.deleteExpired(CUTOFF, limit));
    }

    private ChatRetentionCleanupService service(int batchSize, int maxRetries, Duration timeout, Runnable duringWait) {
        return new ChatRetentionCleanupService(messages, new ChatRetentionProperties(null),
                new ChatRetentionCleanupProperties(true, null, batchSize, Duration.ofMillis(1), maxRetries),
                transactions, Clock.fixed(NOW, ZoneOffset.UTC), timeout, (millis, nanos) -> duringWait.run());
    }

    private void lock(long id) {
        hold("SELECT id FROM chat_messages WHERE id = " + id + " FOR UPDATE");
    }

    /** 다른 연결에서 문장을 실행하고 커밋하지 않은 채 둔다. */
    private Connection hold(String sql) {
        try {
            Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword());
            locks.add(connection);
            connection.setAutoCommit(false);
            connection.createStatement().execute(sql);
            return connection;
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private void awaitLockWait() throws InterruptedException {
        Instant limit = Instant.now().plusSeconds(10);
        while (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'",
                Integer.class) == 0) {
            assertThat(Instant.now()).as("행 잠금에서 기다리기 시작").isBefore(limit);
            Thread.sleep(20);
        }
    }

    private void releaseLocks() {
        try {
            for (Connection lock : locks) {
                lock.close(); // 커밋하지 않은 트랜잭션은 끝난다
            }
            locks.clear();
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void deletesAtOrBeforeTheCutoffOnlyRegardlessOfSoftDeletion() {
        message(CUTOFF);
        message(CUTOFF.minus(1, ChronoUnit.MICROS));
        long softDeleted = message(CUTOFF);
        long kept = message(CUTOFF.plus(1, ChronoUnit.MICROS));
        long keptSoftDeleted = message(CUTOFF.plus(1, ChronoUnit.MICROS));
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id IN (?, ?)", softDeleted, keptSoftDeleted);

        Result result = service(1000, 3, ChatRetentionCleanupService.BATCH_TIMEOUT, () -> { }).cleanup();

        assertThat(result).isEqualTo(new Result(3, Outcome.COMPLETED));
        assertThat(remaining()).containsExactly(kept, keptSoftDeleted);
    }

    @Test
    void batchTakesTheOldestFirstAndBreaksTiesById() {
        long tieFirst = message(OLD);
        long tieSecond = message(OLD);
        long tieThird = message(OLD);
        long oldest = message(OLD.minusSeconds(1));

        assertThat(deleteExpired(3)).isEqualTo(3); // 가장 오래된 것과 같은 시각 중 ID가 작은 둘

        assertThat(remaining()).containsExactly(tieThird).doesNotContain(oldest, tieFirst, tieSecond);
    }

    @Test
    void sameCreatedAtBeyondTheBatchSizeIsFullyDeletedAndRerunIsHarmless() {
        for (int i = 0; i < 25; i++) {
            message(OLD);
        }
        long kept = message(NOW);
        ChatRetentionCleanupService service = service(10, 0, ChatRetentionCleanupService.BATCH_TIMEOUT, () -> { });

        assertThat(service.cleanup()).isEqualTo(new Result(25, Outcome.COMPLETED));
        assertThat(service.cleanup()).isEqualTo(new Result(0, Outcome.COMPLETED));
        assertThat(remaining()).containsExactly(kept);
    }

    /** 묶음 제한 시간이 실제 DELETE에 걸린다: 잠긴 행을 기다리다 취소되고, 같은 묶음의 잠기지 않은 행도 되돌아온다. */
    @Test
    void timeoutCancelsTheDeleteStatementAndRollsTheBatchBack(CapturedOutput output) {
        long free = message(OLD.minusSeconds(1));
        long locked = message(OLD);
        lock(locked);

        int logged = postgres.getLogs().length();
        long started = System.nanoTime();
        Result result = service(10, 0, SHORT, () -> { }).cleanup();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(result).isEqualTo(new Result(0, Outcome.FAILED));
        assertThat(elapsed).isBetween(Duration.ofMillis(900), Duration.ofSeconds(8));
        assertThat(remaining()).containsExactly(free, locked);
        assertThat(postgres.getLogs().substring(logged)).contains("canceling statement due to user request");
        assertThat(output).contains("chat retention cleanup gave up until next run");
    }

    /** CH-D053: 만료 삭제가 커밋하기 전에 온 논리 삭제는 기다렸다가 0건으로 끝난다(응답 204·알림 없음은 app 통합 테스트). */
    @Test
    void softDeleteWaitingForAnUncommittedExpiryDeleteChangesNothing() throws Exception {
        long id = message(OLD);
        Connection expiry = hold("DELETE FROM chat_messages WHERE id = " + id);

        CompletableFuture<Boolean> marked = CompletableFuture.supplyAsync(() -> new TransactionTemplate(transactions)
                .execute(status -> messages.markDeleted(10, id, NOW)));
        awaitLockWait();
        expiry.commit();

        assertThat(marked.get(10, TimeUnit.SECONDS)).isFalse();
        assertThat(remaining()).isEmpty();
    }

    /** 반대 순서: 커밋 전인 논리 삭제를 기다린 만료 삭제는 갱신된 행을 건너뛰지 않고 지운다. */
    @Test
    void expiryDeleteWaitingForAnUncommittedSoftDeleteStillDeletes() throws Exception {
        long id = message(OLD);
        Connection softDelete = hold("UPDATE chat_messages SET deleted_at = now() WHERE id = " + id);

        CompletableFuture<Result> result = CompletableFuture.supplyAsync(
                () -> service(10, 0, ChatRetentionCleanupService.BATCH_TIMEOUT, () -> { }).cleanup());
        awaitLockWait();
        softDelete.commit();

        assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(new Result(1, Outcome.COMPLETED));
        assertThat(remaining()).isEmpty();
    }

    @Test
    void retryContinuesFromRemainingRowsWithoutHoldingAConnectionWhileWaiting() {
        for (int i = 0; i < 4; i++) {
            message(OLD.minusSeconds(10 - i));
        }
        long locked = message(OLD);
        long kept = message(NOW);
        lock(locked);
        List<Integer> activeWhileWaiting = new ArrayList<>();
        List<Integer> rowsWhileWaiting = new ArrayList<>();

        Result result = service(2, 3, SHORT, () -> {
            activeWhileWaiting.add(((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections());
            rowsWhileWaiting.add(remaining().size());
            releaseLocks();
        }).cleanup();

        assertThat(result).isEqualTo(new Result(5, Outcome.COMPLETED));
        assertThat(activeWhileWaiting).containsExactly(0);
        assertThat(rowsWhileWaiting).containsExactly(2); // 앞의 두 묶음은 이미 커밋됐다
        assertThat(remaining()).containsExactly(kept);
    }

    @Test
    void exhaustedRunKeepsCommittedBatchesAndTheNextRunFinishes() {
        message(OLD.minusSeconds(2));
        message(OLD.minusSeconds(1));
        long locked = message(OLD);
        lock(locked);

        assertThat(service(2, 1, SHORT, () -> { }).cleanup()).isEqualTo(new Result(2, Outcome.FAILED));
        assertThat(remaining()).containsExactly(locked);

        releaseLocks();
        assertThat(service(2, 1, SHORT, () -> { }).cleanup()).isEqualTo(new Result(1, Outcome.COMPLETED));
        assertThat(remaining()).isEmpty();
    }
}
