package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
 * BC-T084: 시작한 방송 조회의 부분 인덱스 전후 측정(BC-D083). RF-04 분포(5만 건, 조회 대상 47,100건)에서 Repository가 만든 SQL을 최초·중간·후반
 * 커서로 {@code EXPLAIN (ANALYZE, BUFFERS)}하고 인덱스 없음 → 있음 → 없음 순서로 비교한다. 변형마다 VACUUM (ANALYZE), 커서마다 워밍업 3회를
 * 버리고 5회를 잰다. 출력은 regression-log에 옮긴다. 변형 사이의 조회 결과가 같은지만 단언하고 시간·계획은 단언하지 않는다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.broadcast.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({BroadcastInfoRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class BroadcastStartedOrderPlanTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final int TOTAL = 50_000;
    private static final int ELIGIBLE = 47_100;
    private static final int LIMIT = 100;
    private static final int WARMUPS = 3;
    private static final int RUNS = 5;
    private static final String INDEX = "ix_broadcasts_started_order";
    /** 모든 커서와 변형에 같은 상한을 쓴다. 데이터의 마지막 시작 시각보다 뒤다. */
    private static final Instant BEFORE = Instant.parse("2027-01-01T00:00:00Z");
    private static final Pattern TIME = Pattern.compile("Execution Time: ([0-9.]+) ms");
    private static final Pattern BUFFERS = Pattern.compile("Buffers: shared hit=(\\d+)(?: read=(\\d+))?");

    @Autowired
    private BroadcastInfoRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    /** 분포는 {@code BroadcastPublicListOrderIndexTest}(RF-04 측정 E2)와 같다. 시작 시각은 번호와 섞여 있고 서로 다르다. */
    @BeforeEach
    void insertRepresentativeDistribution() {
        StartedOrderFixture.insert(jdbc, TOTAL);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
    }

    @Test
    void 인덱스_없음_있음_없음을_같은_조건에서_비교한다() {
        Map<String, Cursor> cursors = new LinkedHashMap<>();
        cursors.put("최초", new Cursor(Instant.EPOCH, 0));
        cursors.put("중간(50%)", cursorAt(ELIGIBLE / 2));
        cursors.put("후반(95%)", cursorAt(ELIGIBLE * 95 / 100));

        // 마이그레이션이 만든 정의를 그대로 다시 써서, 인덱스를 바꾸면 측정 대상도 함께 바뀌게 한다
        String createIndex = jdbc.queryForObject("SELECT pg_get_indexdef(?::regclass)", String.class, INDEX);
        jdbc.execute("DROP INDEX " + INDEX);
        Map<String, List<StartedBroadcast>> first = measure("없음 1", cursors);
        jdbc.execute(createIndex);
        Map<String, List<StartedBroadcast>> indexed = measure("있음", cursors);
        System.out.printf("[BC-T084] 크기: 인덱스 %s, 테이블 %s, 전체 인덱스 %s%n",
                size("pg_relation_size('" + INDEX + "')"), size("pg_relation_size('broadcasts')"),
                size("pg_indexes_size('broadcasts')"));
        jdbc.execute("DROP INDEX " + INDEX);
        Map<String, List<StartedBroadcast>> again = measure("없음 2", cursors);
        jdbc.execute(createIndex);

        assertThat(first.values()).allSatisfy(page -> assertThat(page).hasSize(LIMIT));
        assertThat(indexed).isEqualTo(first);
        assertThat(again).isEqualTo(first);
    }

    private record Cursor(Instant startedAt, long broadcastId) {
    }

    private Map<String, List<StartedBroadcast>> measure(String variant, Map<String, Cursor> cursors) {
        jdbc.execute("VACUUM (ANALYZE) broadcasts");
        Map<String, List<StartedBroadcast>> pages = new LinkedHashMap<>();
        cursors.forEach((name, cursor) -> {
            CapturedSql.clear();
            pages.put(name, repository.findStarted(cursor.startedAt(), cursor.broadcastId(), BEFORE, LIMIT));
            String sql = CapturedSql.broadcastQueries().get(0);
            jdbc.execute((ConnectionCallback<Void>) connection -> {
                report(variant, name, connection, sql, cursor);
                return null;
            });
        });
        return pages;
    }

    private static void report(String variant, String name, Connection connection, String sql, Cursor cursor)
            throws SQLException {
        List<Double> times = new ArrayList<>();
        String plan = "";
        for (int run = 0; run < WARMUPS + RUNS; run++) {
            plan = explain(connection, sql, cursor);
            if (run >= WARMUPS) {
                Matcher time = TIME.matcher(plan);
                assertThat(time.find()).isTrue();
                times.add(Double.valueOf(time.group(1)));
            }
        }
        Matcher buffers = BUFFERS.matcher(plan);
        assertThat(buffers.find()).isTrue();
        System.out.printf("[BC-T084] %s | %s | 중앙값 %.3f ms %s | Buffers hit=%s read=%s%n%s%n", variant, name,
                times.stream().sorted().toList().get(RUNS / 2), times, buffers.group(1),
                buffers.group(2) == null ? "0" : buffers.group(2), plan);
    }

    private static String explain(Connection connection, String sql, Cursor cursor) throws SQLException {
        assertThat(sql.chars().filter(c -> c == '?')).hasSize(5);
        try (PreparedStatement statement = connection.prepareStatement("EXPLAIN (ANALYZE, BUFFERS) " + sql)) {
            StartedOrderFixture.bind(statement, cursor.startedAt(), cursor.broadcastId(), BEFORE, LIMIT);
            List<String> lines = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    lines.add(rows.getString(1));
                }
            }
            return String.join(System.lineSeparator(), lines);
        }
    }

    /** 조회 순서로 {@code position}번째 행을 마지막으로 읽은 커서. */
    private Cursor cursorAt(int position) {
        return jdbc.queryForObject("SELECT started_at, id FROM broadcasts WHERE deleted_at IS NULL AND started_at IS NOT NULL "
                        + "ORDER BY started_at, id LIMIT 1 OFFSET ?",
                (row, n) -> new Cursor(row.getObject(1, OffsetDateTime.class).toInstant(), row.getLong(2)), position - 1);
    }

    private String size(String expression) {
        return jdbc.queryForObject("SELECT pg_size_pretty(" + expression + ")", String.class);
    }
}
