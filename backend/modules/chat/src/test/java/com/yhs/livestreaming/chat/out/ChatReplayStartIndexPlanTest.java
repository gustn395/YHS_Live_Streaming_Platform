package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CH-T061 (3): 시각 기준 조회의 인덱스 후보 측정(CH-D082 (5)). 시간이 오래 걸려 환경변수 {@code CHAT_REPLAY_INDEX_MEASUREMENT=true}일 때만 실행한다.
 * 출력은 regression-log에 옮긴다. 변형 사이의 조회 결과가 같은지만 단언하고 시간·계획은 단언하지 않는다.
 *
 * <p>후보마다 없음 → 있음 → 없음으로 재고, 변형마다 테이블을 비워 같은 데이터를 다시 넣은 뒤 {@code VACUUM (ANALYZE)}·{@code CHECKPOINT}·
 * 워밍업을 한다. 그래서 앞 변형이 저장한 메시지가 다음 변형의 데이터·통계에 남지 않는다. INSERT는 여러 건을 한 트랜잭션에 묶은 값이라 메시지마다
 * 커밋하고 동시에 저장하는 실제 전송의 처리량이 아니다.
 */
@EnabledIfEnvironmentVariable(named = "CHAT_REPLAY_INDEX_MEASUREMENT", matches = "true")
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.chat.out.ChatReplayStartIndexPlanTest$CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatReplayStartIndexPlanTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final int TOTAL = 500_000;
    /** 큰 방송은 앞 40만 건에서 4건 중 1건(10만 건)이고 먼저 끝난다. 나머지 40만 건은 400개 방송이 끝까지 나눠 갖는다. */
    private static final long BIG = 1_000L;
    private static final int BIG_ENDS_AT = 400_000;
    private static final long SMALL = 107L;
    /** 측정하며 저장하는 메시지의 4건 중 1건을 받는 방송. 통계와 VACUUM이 아직 따라오지 않은, 방금 끝난 방송을 나타낸다. */
    private static final long RECENT = 2_000L;
    private static final int SAME_TIME_FROM = 320_000;
    private static final int LIMIT = 31;
    private static final int WARMUPS = 3;
    private static final int RUNS = 5;
    private static final int INSERT_ROWS = 20_000;
    private static final int INSERT_ROWS_PER_TRANSACTION = 1_000;
    private static final Instant BASE = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-11-01T00:00:00Z");
    private static final String INDEX = "ix_measured";
    private static final Map<String, String> CANDIDATES = new LinkedHashMap<>();

    static {
        CANDIDATES.put("가", "CREATE INDEX " + INDEX
                + " ON chat_messages (broadcast_id, created_at, id) WHERE deleted_at IS NULL");
        CANDIDATES.put("나", "CREATE INDEX " + INDEX
                + " ON chat_messages (broadcast_id, id) INCLUDE (created_at) WHERE deleted_at IS NULL");
    }

    private static final Pattern INDEX_NAME = Pattern.compile("(?:using|Index Scan on) (\\w+)|(Seq Scan)");
    private static final Pattern TIME = Pattern.compile("Execution Time: ([0-9.]+) ms");
    private static final Pattern BUFFERS = Pattern.compile("Buffers: shared hit=(\\d+)(?: read=(\\d+))?");
    private static final Pattern REMOVED = Pattern.compile("Rows Removed by (?:Filter|Index Recheck): (\\d+)");
    private static final Pattern HEAP_FETCHES = Pattern.compile("Heap Fetches: (\\d+)");

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    /** Hibernate가 만든 SQL을 모은다. */
    public static class CapturedSql implements StatementInspector {
        static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();

        @Override
        public String inspect(String sql) {
            STATEMENTS.add(sql);
            return sql;
        }
    }

    private record Position(long broadcastId, Instant from) {
    }

    private record Measured(double medianMs, List<Double> times, String details, String plans) {
    }

    @Test
    void 후보를_하나씩_없음_있음_없음으로_비교한다() {
        CANDIDATES.forEach((name, createIndex) -> {
            Map<String, List<Long>> first = variant(name + " | 없음 1", null);
            Map<String, List<Long>> indexed = variant(name + " | 있음", createIndex);
            Map<String, List<Long>> again = variant(name + " | 없음 2", null);

            assertThat(first.get("마지막 이후")).isEmpty();
            assertThat(first.get("초반 5%")).hasSize(LIMIT);
            assertThat(indexed).isEqualTo(first);
            assertThat(again).isEqualTo(first);
        });
    }

    /**
     * 후보 나와 기존 (broadcast_id, id) 인덱스의 겹침. 조회마다 기존만 / 둘 다 / 후보만일 때 고르는 인덱스를 본다. "후보만"은 비교하려고
     * 트랜잭션 안에서 기존 인덱스를 지우고 되돌린다. 논리 삭제가 HOT 갱신인지도 센다(deleted_at이 부분 인덱스의 조건 열이 된다).
     */
    @Test
    void 기존_인덱스와_겹치는_조회를_비교한다() {
        seed();
        jdbc.execute("VACUUM (ANALYZE) chat_messages");
        String existing = "ix_chat_messages_broadcast_id_id";
        printQueries("기존만", null);
        printHotUpdates("기존만");
        seed();
        jdbc.execute(CANDIDATES.get("나"));
        jdbc.execute("VACUUM (ANALYZE) chat_messages");
        printQueries("둘 다", null);
        printQueries("후보만", "DROP INDEX " + existing);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname = ?", Long.class, existing)).isOne();
        printHotUpdates("둘 다");
        jdbc.execute("DROP INDEX " + INDEX);
    }

    private void printQueries(String variant, String before) {
        long middle = 200_000;
        CapturedSql.STATEMENTS.clear();
        repository.findHistory(BIG, null, CUTOFF, LIMIT);
        repository.findHistory(BIG, middle, CUTOFF, LIMIT);
        repository.findHistoryAfter(BIG, middle, CUTOFF, LIMIT);
        repository.findFirstVisibleIdFrom(BIG, at(BIG_ENDS_AT / 2), CUTOFF);
        List<String> sql = List.copyOf(CapturedSql.STATEMENTS);
        List<Object[]> values = List.of(new Object[] {BIG, BIG, CUTOFF, LIMIT}, new Object[] {BIG, BIG, middle, CUTOFF, LIMIT},
                new Object[] {BIG, BIG, middle, CUTOFF, LIMIT}, new Object[] {BIG, BIG, CUTOFF, at(BIG_ENDS_AT / 2), 1});
        List<String> names = List.of("최신", "before", "after", "from 시작 위치");
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            connection.setAutoCommit(false);
            try {
                if (before != null) {
                    connection.createStatement().execute(before);
                }
                for (int i = 0; i < names.size(); i++) {
                    explain(connection, sql.get(i), values.get(i));
                    String plan = explain(connection, sql.get(i), values.get(i));
                    print("겹침 | %s | %s | %s | %s ms | %s%n%s", variant, names.get(i), find(INDEX_NAME, plan),
                            find(TIME, plan), details(plan), plan);
                }
                // 삭제된 메시지까지 보는 조회(운영 확인용 등)는 부분 인덱스를 쓸 수 없다
                String all = explain(connection, "SELECT id FROM chat_messages WHERE broadcast_id = ? ORDER BY broadcast_id, id", BIG);
                print("겹침 | %s | 삭제 포함 전체 | %s | %s ms", variant, find(INDEX_NAME, all), find(TIME, all));
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
            return null;
        });
    }

    /** 묶음마다 5,000건 안팎을 논리 삭제한다. 첫 묶음은 워밍업이라 시간에서 뺀다. */
    private void printHotUpdates(String variant) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SELECT pg_stat_force_next_flush()");
                statement.execute("SELECT pg_stat_reset_single_table_counters('chat_messages'::regclass)");
                List<Double> times = new ArrayList<>();
                int updated = 0;
                for (int run = 0; run <= RUNS; run++) {
                    statement.execute("CHECKPOINT");
                    long started = System.nanoTime();
                    updated += statement.executeUpdate("UPDATE chat_messages SET deleted_at = now() WHERE deleted_at IS NULL "
                            + "AND id % 100 = " + (run * 7 + 1));
                    if (run > 0) {
                        times.add(millisSince(started));
                    }
                }
                statement.execute("SELECT pg_stat_force_next_flush()");
                statement.execute("SELECT pg_stat_clear_snapshot()");
                try (ResultSet row = statement.executeQuery("SELECT n_tup_upd, n_tup_hot_upd FROM pg_stat_user_tables "
                        + "WHERE relname = 'chat_messages'")) {
                    assertThat(row.next()).isTrue();
                    print("논리 삭제 | %s | 갱신 %d(통계 %d, HOT %d) | 묶음 중앙값 %.0f ms %s", variant, updated, row.getLong(1),
                            row.getLong(2), median(times), rounded(times));
                }
            }
            return null;
        });
    }

    private Map<String, List<Long>> variant(String name, String createIndex) {
        seed();
        if (createIndex != null) {
            long started = System.nanoTime();
            jdbc.execute(createIndex);
            print("%s | 인덱스 생성 %.0f ms", name, millisSince(started));
        }
        jdbc.execute("VACUUM (ANALYZE) chat_messages");
        jdbc.execute("CHECKPOINT");
        print("%s | 크기: 후보 %s, 기존 (broadcast_id, id) %s, 테이블 %s, 전체 인덱스 %s", name,
                createIndex == null ? "-" : size("pg_relation_size('" + INDEX + "')"),
                size("pg_relation_size('ix_chat_messages_broadcast_id_id')"),
                size("pg_relation_size('chat_messages')"), size("pg_indexes_size('chat_messages')"));

        Map<String, List<Long>> results = new LinkedHashMap<>();
        positions().forEach((condition, position) -> results.put(condition, measure(name, condition, position)));

        insertBatch(TOTAL); // 워밍업, 버린다
        List<Double> inserts = new ArrayList<>();
        for (int run = 1; run <= RUNS; run++) {
            jdbc.execute("CHECKPOINT");
            inserts.add(insertBatch(TOTAL + run * INSERT_ROWS));
        }
        double median = median(inserts);
        print("%s | INSERT %d건(트랜잭션당 %d건) 중앙값 %.0f ms(%.0f건/s) %s", name, INSERT_ROWS,
                INSERT_ROWS_PER_TRANSACTION, median, INSERT_ROWS / median * 1000, rounded(inserts));

        // 새로 저장한 페이지는 VACUUM 전이라 Index Only Scan도 테이블을 확인한다(Heap Fetches)
        int saved = (RUNS + 1) * INSERT_ROWS;
        measure(name, "저장 뒤 후반 95%", positions().get("후반 95%"));
        measure(name, "저장 뒤 최근 방송 중간", new Position(RECENT, at(TOTAL + saved / 2)));
        measure(name, "저장 뒤 최근 방송 후반 95%", new Position(RECENT, at(TOTAL + saved * 95 / 100)));
        jdbc.execute("DROP INDEX IF EXISTS " + INDEX);
        return results;
    }

    private static Map<String, Position> positions() {
        Map<String, Position> positions = new LinkedHashMap<>();
        positions.put("초반 5%", new Position(BIG, at(BIG_ENDS_AT * 5 / 100)));
        positions.put("중간 50%", new Position(BIG, at(BIG_ENDS_AT / 2)));
        positions.put("후반 95%", new Position(BIG, at(BIG_ENDS_AT * 95 / 100)));
        positions.put("마지막 이후", new Position(BIG, at(BIG_ENDS_AT)));
        positions.put("작은 방송 50%", new Position(SMALL, at(TOTAL / 2)));
        positions.put("동일 시각 1,000건", new Position(BIG, at(SAME_TIME_FROM)));
        return positions;
    }

    /** 100ms마다 한 건이다. {@link #SAME_TIME_FROM}부터 4,000건은 같은 시각이라 큰 방송의 1,000건이 겹친다. */
    private static Instant at(int n) {
        return BASE.plusMillis(100L * n);
    }

    /** 순서·방송·시각·삭제(20건 중 1건)가 항상 같은 50만 건. 자동 VACUUM이 측정 중에 끼어들지 않게 이 테이블만 끈다. */
    private void seed() {
        jdbc.execute("DROP INDEX IF EXISTS ix_chat_messages_replay_start"); // 채택한 인덱스가 "없음"에 섞이지 않게 한다
        jdbc.execute("ALTER TABLE chat_messages SET (autovacuum_enabled = false)");
        jdbc.execute("TRUNCATE chat_messages RESTART IDENTITY");
        jdbc.update("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at, "
                + "deleted_at) SELECT CASE WHEN n % 4 = 0 AND n < 400000 THEN 1000 ELSE 1 + (n / 4) % 100 + 100 * (n % 4) END, "
                + "n % 1000, gen_random_uuid(), 'TEXT', repeat('메시지', 1 + n % 10), "
                + "?::timestamptz + (CASE WHEN n BETWEEN 320000 AND 323999 THEN 320000 ELSE n END) * interval '100 milliseconds', "
                + "CASE WHEN (n / 4) % 20 = 3 THEN ?::timestamptz END FROM generate_series(0, ?) n",
                BASE.toString(), BASE.toString(), TOTAL - 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE broadcast_id = ?", Long.class, BIG))
                .isEqualTo(100_000);
    }

    /** 배치 INSERT 총시간(ms). 시각은 seed에 이어지고 방송마다 섞여 있다. */
    private double insertBatch(int firstN) {
        return jdbc.execute((ConnectionCallback<Double>) connection -> {
            connection.setAutoCommit(false);
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO chat_messages (broadcast_id, sender_id, "
                    + "client_message_id, message_type, content, created_at) VALUES (?, ?, ?, 'TEXT', ?, ?)")) {
                long started = System.nanoTime();
                for (int i = 0; i < INSERT_ROWS; i++) {
                    int n = firstN + i;
                    insert.setLong(1, n % 4 == 0 ? RECENT : 1 + (n / 4) % 100 + 100 * (n % 4));
                    insert.setLong(2, n % 1000);
                    insert.setObject(3, UUID.randomUUID());
                    insert.setString(4, "메시지".repeat(1 + n % 10));
                    insert.setObject(5, OffsetDateTime.ofInstant(at(n), ZoneOffset.UTC));
                    insert.addBatch();
                    if ((i + 1) % INSERT_ROWS_PER_TRANSACTION == 0) {
                        insert.executeBatch();
                        connection.commit();
                    }
                }
                return millisSince(started);
            } finally {
                connection.setAutoCommit(true);
            }
        });
    }

    /** 시작 위치 SQL과 메시지 SQL의 실행 시간 합을 잰다. 시작 위치가 없으면 첫 SQL만 실행된다. */
    private List<Long> measure(String variant, String condition, Position position) {
        CapturedSql.STATEMENTS.clear();
        Long first = repository.findFirstVisibleIdFrom(position.broadcastId(), position.from(), CUTOFF).orElse(null);
        List<Long> page = first == null ? List.of()
                : repository.findHistoryAfter(position.broadcastId(), first - 1, CUTOFF, LIMIT).stream()
                        .map(ChatMessage::getId).toList();
        assertThat(CapturedSql.STATEMENTS).hasSize(first == null ? 1 : 2);
        List<String> sql = List.copyOf(CapturedSql.STATEMENTS);

        Measured measured = jdbc.execute((ConnectionCallback<Measured>) connection -> {
            List<Double> times = new ArrayList<>();
            List<String> plans = List.of();
            for (int run = 0; run < WARMUPS + RUNS; run++) {
                plans = new ArrayList<>();
                plans.add(explain(connection, sql.get(0), position.broadcastId(), position.broadcastId(), CUTOFF,
                        position.from(), 1));
                if (first != null) {
                    plans.add(explain(connection, sql.get(1), position.broadcastId(), position.broadcastId(), first - 1,
                            CUTOFF, LIMIT));
                }
                if (run >= WARMUPS) {
                    times.add(plans.stream().mapToDouble(plan -> Double.parseDouble(find(TIME, plan))).sum());
                }
            }
            return new Measured(median(times), times, String.join(" / ", plans.stream().map(this::details).toList()),
                    String.join("\n", plans));
        });
        print("%s | %s | 중앙값 %.3f ms %s | %s%n%s", variant, condition, measured.medianMs(), rounded(measured.times()),
                measured.details(), measured.plans());
        return page;
    }

    private String details(String plan) {
        long removed = REMOVED.matcher(plan).results().mapToLong(m -> Long.parseLong(m.group(1))).sum();
        Matcher buffers = BUFFERS.matcher(plan);
        assertThat(buffers.find()).isTrue();
        String heap = find(HEAP_FETCHES, plan);
        return "Buffers hit=" + buffers.group(1) + " read=" + (buffers.group(2) == null ? "0" : buffers.group(2))
                + " 제거 " + removed + " Sort " + (plan.contains("Sort Key") ? "있음" : "없음")
                + " Heap Fetches " + (heap == null ? "-" : heap);
    }

    private static String explain(Connection connection, String sql, Object... values) throws SQLException {
        assertThat(sql.chars().filter(c -> c == '?')).as(sql).hasSize(values.length);
        try (PreparedStatement statement = connection.prepareStatement("EXPLAIN (ANALYZE, BUFFERS) " + sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1,
                        values[i] instanceof Instant instant ? OffsetDateTime.ofInstant(instant, ZoneOffset.UTC) : values[i]);
            }
            List<String> lines = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    lines.add(rows.getString(1));
                }
            }
            return String.join("\n", lines);
        }
    }

    private static String find(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return !matcher.find() ? null : matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
    }

    private static double median(List<Double> values) {
        return values.stream().sorted().toList().get(values.size() / 2);
    }

    private static List<String> rounded(List<Double> values) {
        return values.stream().map(value -> String.format("%.3f", value)).toList();
    }

    private static double millisSince(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000.0;
    }

    private String size(String expression) {
        return jdbc.queryForObject("SELECT pg_size_pretty(" + expression + ")", String.class);
    }

    private static void print(String format, Object... args) {
        System.out.printf("[CH-T061] " + format + "%n", args);
    }
}
