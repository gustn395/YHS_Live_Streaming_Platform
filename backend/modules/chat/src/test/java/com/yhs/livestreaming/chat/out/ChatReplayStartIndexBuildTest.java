package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.app.ChatMessageLockTimeoutException;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
 * CH-T061 (3): 시작 위치 인덱스의 생성 시간과 생성 잠금 측정(CH-D082 (8)). {@link ChatReplayStartIndexPlanTest}와 같은 환경변수로만 실행한다.
 * 채팅 저장은 운영과 같은 {@link ChatMessageRepositoryAdapter#append}와 기본 한도 2초(CH-D021)로 부른다.
 */
@EnabledIfEnvironmentVariable(named = "CHAT_REPLAY_INDEX_MEASUREMENT", matches = "true")
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatReplayStartIndexBuildTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final String CREATE = "CREATE INDEX ix_measured ON chat_messages (broadcast_id, id) INCLUDE (created_at) "
            + "WHERE deleted_at IS NULL";
    private static final int RUNS = 5;
    private static final long BROADCAST = 900_001L;
    private static final long OTHER_BROADCAST = 900_002L;

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private record Outcome(String result, double millis) {
        @Override
        public String toString() {
            return "%s %.0f ms".formatted(result, millis);
        }
    }

    private interface Sql {
        void run(Statement statement) throws SQLException;
    }

    @Test
    void 생성_시간과_저장_대기를_잰다() throws Exception {
        print("설정 | %s, maintenance_work_mem %s, 병렬 유지보수 작업자 %s, shared_buffers %s",
                jdbc.queryForObject("SHOW server_version", String.class), jdbc.queryForObject("SHOW maintenance_work_mem", String.class),
                jdbc.queryForObject("SHOW max_parallel_maintenance_workers", String.class),
                jdbc.queryForObject("SHOW shared_buffers", String.class));
        jdbc.execute("ALTER TABLE chat_messages SET (autovacuum_enabled = false)");
        jdbc.execute("DROP INDEX IF EXISTS ix_chat_messages_replay_start"); // 채택한 인덱스가 "없음"에 섞이지 않게 한다
        int rows = 0;
        for (int total : List.of(500_000, 1_000_000, 2_000_000)) {
            fill(rows, total);
            rows = total;
            jdbc.execute("VACUUM (ANALYZE) chat_messages");
            List<String> times = new ArrayList<>();
            List<Double> millis = new ArrayList<>();
            String size = null;
            for (int run = 0; run < RUNS; run++) {
                jdbc.execute("CHECKPOINT");
                Outcome built = timed(() -> {
                    jdbc.execute(CREATE);
                    return "생성";
                });
                millis.add(built.millis());
                times.add("%.0f".formatted(built.millis()));
                size = jdbc.queryForObject("SELECT pg_size_pretty(pg_relation_size('ix_measured'))", String.class);
                jdbc.execute("DROP INDEX ix_measured");
            }
            print("생성 시간 | %d건 | 테이블 %s, 인덱스 %s | 중앙값 %.0f ms %s", total,
                    jdbc.queryForObject("SELECT pg_size_pretty(pg_relation_size('chat_messages'))", String.class), size,
                    millis.stream().sorted().toList().get(RUNS / 2), times);
        }

        ExecutorService threads = Executors.newFixedThreadPool(5);
        try {
            // 1. 끝나지 않은 저장이 있어 인덱스 생성이 기다리고, 그 뒤에 온 저장도 줄을 선다
            for (String limit : List.of("0", "500ms", "1s", "3s")) {
                waitingBehindWriter(threads, limit);
            }
            // 2. 앞선 저장이 없고, 인덱스를 만드는 동안 온 저장이 기다린다
            for (int run = 1; run <= 3; run++) {
                Future<Outcome> build = threads.submit(() -> ddl("0", Duration.ZERO));
                awaitDdl(true);
                Future<Outcome> send = threads.submit(() -> append(BROADCAST));
                print("생성 중 저장 | %d회 | 생성 %s | 저장 %s", run, get(build), get(send));
                jdbc.execute("DROP INDEX ix_measured");
            }
            // 3. 만든 뒤 커밋이 늦어 2초를 넘기는 경우. 잠금은 마이그레이션 트랜잭션이 끝날 때 풀린다
            Future<Outcome> build = threads.submit(() -> ddl("0", Duration.ofSeconds(4)));
            awaitDdl(true);
            Future<Outcome> first = threads.submit(() -> append(BROADCAST));
            awaitWaiting("insert into chat_messages%");
            Future<Outcome> sameBroadcast = threads.submit(() -> append(BROADCAST));
            Future<Outcome> other = threads.submit(() -> append(OTHER_BROADCAST));
            Outcome read = timed(() -> repository.findHistory(BROADCAST, null, Instant.EPOCH, 31).isEmpty() ? "빈 목록" : "조회");
            print("잠금이 2초를 넘김 | 첫 저장 %s | 같은 방송 다음 저장 %s | 다른 방송 저장 %s | 조회 %s | 생성·커밋 %s",
                    get(first), get(sameBroadcast), get(other), read, get(build));
        } finally {
            threads.shutdownNow();
        }
    }

    private void waitingBehindWriter(ExecutorService threads, String limit) throws Exception {
        try (Connection writer = dataSource.getConnection()) {
            writer.setAutoCommit(false);
            try (Statement statement = writer.createStatement()) {
                statement.execute("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, "
                        + "created_at) VALUES (1, 1, gen_random_uuid(), 'TEXT', '앞선 저장', now())");
                Future<Outcome> build = threads.submit(() -> ddl(limit, Duration.ZERO));
                awaitDdl(false);
                Future<Outcome> send = threads.submit(() -> append(BROADCAST));
                Outcome read = timed(() -> repository.findHistory(BROADCAST, null, Instant.EPOCH, 31).isEmpty() ? "빈 목록" : "조회");
                Outcome sent = get(send);
                Outcome waited = limit.equals("0") ? null : get(build);
                writer.rollback();
                print("앞선 저장 대기 | 생성 lock_timeout %s | 생성 %s | 뒤에 온 저장 %s | 조회 %s", limit,
                        waited == null ? "앞선 저장이 끝난 뒤 " + get(build) + "(대기 포함)" : waited, sent, read);
            } finally {
                writer.rollback();
                writer.setAutoCommit(true);
            }
        }
        jdbc.execute("DROP INDEX IF EXISTS ix_measured");
    }

    /** 마이그레이션처럼 한 트랜잭션에서 한도를 정하고 만든 뒤 커밋한다. */
    private Outcome ddl(String lockTimeout, Duration beforeCommit) {
        return timed(() -> {
            try (Connection connection = dataSource.getConnection()) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SET LOCAL lock_timeout = '" + lockTimeout + "'");
                    statement.execute(CREATE);
                    if (!beforeCommit.isZero()) {
                        statement.execute("SELECT pg_sleep(" + beforeCommit.toSeconds() + ")");
                    }
                    connection.commit();
                    return "성공";
                } catch (SQLException e) {
                    connection.rollback();
                    return "실패(" + e.getSQLState() + ")";
                } finally {
                    connection.setAutoCommit(true);
                }
            }
        });
    }

    private Outcome append(long broadcastId) {
        return timed(() -> {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> repository.append(ChatMessage.text(
                        broadcastId, 1L, UUID.randomUUID(), MessageContent.of("메시지"), Instant.now())));
                return "성공";
            } catch (ChatMessageLockTimeoutException e) {
                return "실패(대기 한도)";
            }
        });
    }

    /** CREATE INDEX가 테이블 잠금을 얻었거나(granted) 기다리는 상태가 될 때까지 확인한다. */
    private void awaitDdl(boolean granted) throws InterruptedException {
        await("SELECT count(*) FROM pg_locks WHERE relation = 'chat_messages'::regclass AND mode = 'ShareLock' AND granted = "
                + granted);
    }

    private void awaitWaiting(String query) throws InterruptedException {
        await("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query ILIKE '" + query + "'");
    }

    private void await(String countSql) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (jdbc.queryForObject(countSql, Long.class) == 0) {
            assertThat(System.nanoTime()).as(countSql).isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    private static Outcome get(Future<Outcome> future) throws Exception {
        return future.get(60, TimeUnit.SECONDS);
    }

    private static Outcome timed(Callable<String> work) {
        long started = System.nanoTime();
        try {
            String result = work.call();
            return new Outcome(result, (System.nanoTime() - started) / 1_000_000.0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** {@code from}번째부터 {@code to}번째 앞까지 더한다. 1,000개 방송에 고르게, 20건 중 1건은 삭제 상태다. */
    private void fill(int from, int to) {
        jdbc.update("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at, "
                + "deleted_at) SELECT 1 + n % 1000, n % 1000, gen_random_uuid(), 'TEXT', repeat('메시지', 1 + n % 10), "
                + "timestamptz '2026-12-01 00:00:00+00' + n * interval '100 milliseconds', "
                + "CASE WHEN (n / 1000) % 20 = 3 THEN now() END FROM generate_series(?, ?) n", from, to - 1);
    }

    private static void print(String format, Object... args) {
        System.out.printf("[CH-T061] " + format + "%n", args);
    }
}
