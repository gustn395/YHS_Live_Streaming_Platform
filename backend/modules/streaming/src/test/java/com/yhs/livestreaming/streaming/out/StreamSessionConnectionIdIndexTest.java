package com.yhs.livestreaming.streaming.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * RF-07 연결 식별자 조회 인덱스 회귀 검증(RF-D028). (1) Flyway가 만든 인덱스가 의도한 테이블·열·정의(일반 B-tree, UNIQUE·부분 조건
 * 없음)와 같고, connection_id를 앞 열로 쓰는 인덱스가 하나뿐인지 본다. (2) 대표 분포(RF-07 측정 D1 규모: 끝난 세션 이력 위주)를
 * 커밋·ANALYZE하고, Repository가 실제로 만든 {@code findByConnectionId} SQL을 운영과 같은 pgjdbc 기본값으로 한 연결에서 반복
 * 실행한다. {@code pg_prepared_statements}의 generic·custom 실행 횟수로 실제로 선택된 계획을 판정해, 그 계획이 이 인덱스를 쓰고
 * 테이블 전체를 훑지 않는지만 단언한다. 계획 전체를 고정하지 않고, 인덱스 사용을 강제하는 설정(enable_seqscan 등)도 쓰지 않는다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.streaming.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({StreamSessionRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class StreamSessionConnectionIdIndexTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final String INDEX = "ix_stream_sessions_connection_id";
    /** 끝난 세션 이력(CLOSED, 연결 식별자 있음). Seq Scan보다 인덱스가 싸게 판정될 만큼의 이력 규모다(RF-07 측정 분포보다 작다). */
    private static final int CLOSED = 20_000;
    private static final int ACTIVE = 200;
    private static final int CONNECTING = 20;
    /** 연결 식별자가 아직 없는 세션(PREPARING). */
    private static final int PREPARING = 50;
    /** pgjdbc 기본 prepareThreshold(5) 뒤 서버 쪽 이름 있는 문장이 되고, PostgreSQL이 custom 5회 뒤 generic을 고려할 만큼 반복한다. */
    private static final int EXECUTIONS = 12;

    @Autowired
    private StreamSessionRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * 끝난 세션은 방송 1만 개에 나눠 두고, 유효 세션(ACTIVE·CONNECTING·PREPARING)은 방송마다 하나씩 둔다(ST-D012 부분 UNIQUE).
     * 자격증명 해시는 측정용 합성 값이다.
     */
    @BeforeEach
    void insertRepresentativeDistribution() {
        jdbc.update("""
                INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash,
                    credential_expires_at, started_at, ended_at, version, created_at, updated_at)
                SELECT gen_random_uuid(), s.broadcast_id, 20, s.status,
                       CASE WHEN s.status = 'PREPARING' THEN NULL ELSE gen_random_uuid()::text END,
                       md5('rf07-index-a-' || i) || md5('rf07-index-b-' || i),
                       TIMESTAMPTZ '2026-12-01 00:05:00+00',
                       CASE WHEN s.status IN ('CLOSED', 'ACTIVE') THEN TIMESTAMPTZ '2026-12-01 00:00:10+00' END,
                       CASE WHEN s.status = 'CLOSED' THEN TIMESTAMPTZ '2026-12-01 01:00:00+00' END,
                       0, TIMESTAMPTZ '2026-12-01 00:00:00+00' + i * interval '1 second', now()
                FROM generate_series(1, %d) AS i
                CROSS JOIN LATERAL (SELECT
                       CASE WHEN i <= %d THEN 'CLOSED' WHEN i <= %d THEN 'ACTIVE' WHEN i <= %d THEN 'CONNECTING'
                            ELSE 'PREPARING' END AS status,
                       CASE WHEN i <= %d THEN (i %% 10000) + 1 ELSE 100000 + i END AS broadcast_id) s
                """.formatted(CLOSED + ACTIVE + CONNECTING + PREPARING, CLOSED, CLOSED + ACTIVE,
                CLOSED + ACTIVE + CONNECTING, CLOSED));
        jdbc.execute("ANALYZE stream_sessions");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
    }

    @Test
    void 연결_식별자_인덱스는_stream_sessions의_connection_id_한_열에_대한_일반_B_tree다() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT t.relname AS table_name, i.indisunique AS is_unique, i.indisvalid AS is_valid,
                       pg_get_indexdef(i.indexrelid) AS definition
                FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid JOIN pg_class t ON t.oid = i.indrelid
                WHERE c.relname = ?
                """, INDEX);

        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("table_name")).isEqualTo("stream_sessions");
        assertThat(row.get("is_unique")).isEqualTo(false);
        assertThat(row.get("is_valid")).isEqualTo(true);
        assertThat(row.get("definition"))
                .isEqualTo("CREATE INDEX " + INDEX + " ON public.stream_sessions USING btree (connection_id)");
    }

    @Test
    void connection_id를_앞_열로_쓰는_인덱스는_하나뿐이다() {
        List<String> definitions = jdbc.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'stream_sessions' AND indexdef LIKE '%(connection_id%'",
                String.class);

        assertThat(definitions).singleElement().asString().contains(INDEX);
    }

    @Test
    void 송출_중_연결을_찾는_Repository_SQL은_반복_실행_때_선택되는_계획에서_연결_식별자_인덱스를_쓴다() {
        String connectionId = jdbc.queryForObject(
                "SELECT connection_id FROM stream_sessions WHERE status = 'ACTIVE' ORDER BY created_at LIMIT 1",
                String.class);
        assertThat(repository.findByConnectionId(connectionId)).hasSize(1);

        Plans plans = plansOfRepeatedExecution(connectionId);

        assertChosenPlanUsesIndex(plans);
    }

    @Test
    void 기록에_없는_연결을_찾는_Repository_SQL도_선택되는_계획에서_연결_식별자_인덱스를_쓴다() {
        String missing = "rf07-missing-connection";
        assertThat(repository.findByConnectionId(missing)).isEmpty();

        Plans plans = plansOfRepeatedExecution(missing);

        assertChosenPlanUsesIndex(plans);
    }

    private static void assertChosenPlanUsesIndex(Plans plans) {
        assertThat(plans.chosen()).as("선택된 %s 계획%n%s", plans.chosenKind(), plans.chosen())
                .contains(INDEX)
                .doesNotContain("Seq Scan on stream_sessions");
    }

    private record Plans(String chosenKind, String chosen, String custom, String generic) {
    }

    /** Repository가 만든 연결 식별자 조회 SQL을 한 연결에서 반복 실행하고, 실제로 선택된 계획과 두 계획을 돌려준다. */
    private Plans plansOfRepeatedExecution(String connectionId) {
        String sql = connectionSql(connectionId);
        return jdbc.execute((ConnectionCallback<Plans>) connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int run = 0; run < EXECUTIONS; run++) {
                    statement.setString(1, connectionId);
                    try (ResultSet rows = statement.executeQuery()) {
                        while (rows.next()) {
                            // 결과를 끝까지 읽어 실행을 마친다
                        }
                    }
                }
                long[] counts = planCounts(connection);
                String custom = explain(connection, "EXPLAIN " + sql, connectionId);
                String generic = genericPlan(connection, sql, connectionId);
                String kind = counts[0] > 0 ? "generic" : "custom";
                System.out.printf("[RF-07 연결 식별자 인덱스] generic_plans=%d custom_plans=%d 선택=%s%n[custom]%n%s%n"
                        + "[generic]%n%s%n", counts[0], counts[1], kind, custom, generic);
                return new Plans(kind, kind.equals("generic") ? generic : custom, custom, generic);
            }
        });
    }

    private String connectionSql(String connectionId) {
        CapturedSql.clear();
        repository.findByConnectionId(connectionId);
        List<String> queries = CapturedSql.sessionQueries();
        assertThat(queries).as("Repository가 연결 식별자 조회 SQL 하나를 만들어야 한다").hasSize(1);
        assertThat(queries.get(0)).containsIgnoringCase("connection_id=?");
        return queries.get(0);
    }

    private static long[] planCounts(Connection connection) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("SELECT generic_plans, custom_plans "
                + "FROM pg_prepared_statements WHERE statement ILIKE '%from stream_sessions%connection_id%'");
                ResultSet row = query.executeQuery()) {
            assertThat(row.next()).as("반복 실행한 조회 문장이 서버 쪽 prepared statement가 되어야 한다").isTrue();
            return new long[] {row.getLong(1), row.getLong(2)};
        }
    }

    private static String explain(Connection connection, String sql, String connectionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            if (connectionId != null) {
                statement.setString(1, connectionId);
            }
            List<String> lines = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    lines.add(rows.getString(1));
                }
            }
            return String.join(System.lineSeparator(), lines);
        }
    }

    /**
     * 같은 SQL을 SQL 수준 PREPARE로 만들고 generic 계획을 강제해 EXPLAIN EXECUTE한 결과(RF-04 {@code BroadcastPublicListOrderIndexTest}와
     * 같은 방식). 강제 설정은 이 연결에서 계획을 보여 줄 때만 쓰고 곧바로 되돌린다. 값은 측정용 합성 문자열이라 SQL에 그대로 넣는다.
     */
    private static String genericPlan(Connection connection, String sql, String connectionId) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PREPARE rf07_connection AS " + sql.replace("?", "$1"));
            try {
                statement.execute("SET plan_cache_mode = force_generic_plan");
                return explain(connection, "EXPLAIN EXECUTE rf07_connection('" + connectionId.replace("'", "''") + "')",
                        null);
            } finally {
                statement.execute("RESET plan_cache_mode");
                statement.execute("DEALLOCATE rf07_connection");
            }
        }
    }
}
