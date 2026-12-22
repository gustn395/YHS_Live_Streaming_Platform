package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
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
 * RF-04 공개 목록 정렬 인덱스 회귀 검증(RF-D025, R3 Q1 조건). 대표 분포(RF-04 측정 E2: 5만 건, 공개 대상 1만 1천 건)를 커밋·ANALYZE하고,
 * Repository가 실제로 만든 목록 SQL을 운영과 같은 pgjdbc 기본값(prepareThreshold 5)으로 한 연결에서 반복 실행한다. 그다음
 * {@code pg_prepared_statements}의 generic·custom 실행 횟수로 <b>실제로 선택된 계획</b>을 판정하고, 그 계획에 정렬(Sort) 노드가 없는지
 * 단언한다. 인덱스 이름이나 계획 전체를 고정하지 않고, 인덱스 사용을 강제하는 설정(enable_seqscan 등)도 쓰지 않는다. custom·generic
 * 두 계획은 모두 출력해 기록한다(계획이 다르면 성능 판정은 RF-04 측정 결과로 한다).
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.broadcast.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({BroadcastRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class BroadcastPublicListOrderIndexTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final int SIZE = 20;
    private static final int TOTAL = 50_000;
    private static final int PUBLIC = 11_000;
    /** pgjdbc 기본 prepareThreshold(5) 뒤 서버 쪽 이름 있는 문장이 되고, PostgreSQL이 custom 5회 뒤 generic을 고려할 만큼 반복한다. */
    private static final int EXECUTIONS = 12;

    @Autowired
    private BroadcastRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * 1~10000 LIVE, 10001~11000 INTERRUPTED, 11001~12000 READY, 그 뒤 ENDED. READY·ENDED의 5%는 논리 삭제.
     * 시작 시각은 번호와 섞어(곱셈 해시) 상태 순서와 시간 순서가 겹치지 않게 한다.
     */
    @BeforeEach
    void insertRepresentativeDistribution() {
        jdbc.update("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT (i %% 200) + 1, '방송 ' || i, md5('rf04-order-' || i), s.status,
                       CASE WHEN s.status = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s.status = 'READY' THEN NULL ELSE s.started END,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '60 seconds' END,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '240 seconds' END,
                       CASE WHEN s.status = 'ENDED' THEN s.started + interval '1 hour' END,
                       CASE WHEN s.status IN ('READY', 'ENDED') AND i %% 20 = 0 THEN now() END,
                       0, TIMESTAMPTZ '2026-11-01 00:00:00+00', TIMESTAMPTZ '2026-11-01 00:00:00+00'
                FROM generate_series(1, %d) AS i
                CROSS JOIN LATERAL (SELECT
                       CASE WHEN i <= 10000 THEN 'LIVE' WHEN i <= 11000 THEN 'INTERRUPTED'
                            WHEN i <= 12000 THEN 'READY' ELSE 'ENDED' END AS status,
                       TIMESTAMPTZ '2026-12-01 00:00:00+00' + ((i::bigint * 7919) %% %d) * interval '1 second' AS started) s
                """.formatted(TOTAL, TOTAL));
        jdbc.execute("ANALYZE broadcasts");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
    }

    @Test
    void 첫_페이지는_반복_실행_때_선택되는_계획에서_정렬하지_않는다() {
        assertThat(repository.findPublic(null, 0, SIZE).getTotalElements()).isEqualTo(PUBLIC);

        Plans plans = plansOfRepeatedExecution(0);

        assertThat(plans.chosen()).as("선택된 %s 계획%n%s", plans.chosenKind(), plans.chosen()).doesNotContain("Sort  (");
    }

    @Test
    void 중간_페이지는_반복_실행_때_선택되는_계획에서_정렬하지_않는다() {
        Plans plans = plansOfRepeatedExecution(PUBLIC / 2);

        assertThat(plans.chosen()).as("선택된 %s 계획%n%s", plans.chosenKind(), plans.chosen()).doesNotContain("Sort  (");
    }

    private record Plans(String chosenKind, String chosen, String custom, String generic) {
    }

    /** Repository가 만든 목록 SQL을 한 연결에서 반복 실행하고, 실제로 선택된 계획과 두 계획을 돌려준다. */
    private Plans plansOfRepeatedExecution(int offset) {
        String sql = contentSql(offset);
        List<Object> binds = new ArrayList<>();
        if (offset > 0) {
            binds.add(offset);
        }
        binds.add(SIZE);
        return jdbc.execute((ConnectionCallback<Plans>) connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int run = 0; run < EXECUTIONS; run++) {
                    bind(statement, binds);
                    try (ResultSet rows = statement.executeQuery()) {
                        while (rows.next()) {
                            // 결과를 끝까지 읽어 실행을 마친다
                        }
                    }
                }
                long[] counts = planCounts(connection);
                String custom = explain(connection, "EXPLAIN " + sql, binds);
                String generic = genericPlan(connection, sql, binds);
                String kind = counts[0] > 0 ? "generic" : "custom";
                System.out.printf("[RF-04 c2] offset=%d generic_plans=%d custom_plans=%d 선택=%s%n[custom]%n%s%n"
                        + "[generic]%n%s%n", offset, counts[0], counts[1], kind, custom, generic);
                return new Plans(kind, kind.equals("generic") ? generic : custom, custom, generic);
            }
        });
    }

    private String contentSql(int offset) {
        CapturedSql.clear();
        repository.findPublic(null, offset / SIZE, SIZE);
        return CapturedSql.broadcastQueries().stream().filter(sql -> !sql.toLowerCase().contains("count("))
                .findFirst().orElseThrow();
    }

    private static long[] planCounts(Connection connection) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("SELECT generic_plans, custom_plans "
                + "FROM pg_prepared_statements WHERE statement ILIKE '%from broadcasts%order by case%'");
                ResultSet row = query.executeQuery()) {
            assertThat(row.next()).as("반복 실행한 목록 문장이 서버 쪽 prepared statement가 되어야 한다").isTrue();
            return new long[] {row.getLong(1), row.getLong(2)};
        }
    }

    private static String explain(Connection connection, String sql, List<Object> binds) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, binds);
            List<String> lines = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    lines.add(rows.getString(1));
                }
            }
            return String.join(System.lineSeparator(), lines);
        }
    }

    private static void bind(PreparedStatement statement, List<Object> binds) throws SQLException {
        for (int i = 0; i < binds.size(); i++) {
            statement.setObject(i + 1, binds.get(i));
        }
    }

    /**
     * 같은 SQL을 SQL 수준 PREPARE로 만들고 generic 계획을 강제해 EXPLAIN EXECUTE한 결과. JDBC로 {@code $n}을 직접 보내면 드라이버가
     * 바인딩 자리로 해석하므로 이 방식을 쓴다. 강제 설정은 이 연결에서 계획을 보여 줄 때만 쓰고 곧바로 되돌린다.
     */
    private static String genericPlan(Connection connection, String sql, List<Object> binds) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PREPARE rf04_order AS " + numbered(sql));
            try {
                statement.execute("SET plan_cache_mode = force_generic_plan");
                List<String> values = binds.stream().map(String::valueOf).toList();
                return explain(connection, "EXPLAIN EXECUTE rf04_order(" + String.join(", ", values) + ")", List.of());
            } finally {
                statement.execute("RESET plan_cache_mode");
                statement.execute("DEALLOCATE rf04_order");
            }
        }
    }

    private static String numbered(String sql) {
        StringBuilder out = new StringBuilder();
        int n = 0;
        for (char c : sql.toCharArray()) {
            out.append(c == '?' ? "$" + (++n) : String.valueOf(c));
        }
        return out.toString();
    }
}
