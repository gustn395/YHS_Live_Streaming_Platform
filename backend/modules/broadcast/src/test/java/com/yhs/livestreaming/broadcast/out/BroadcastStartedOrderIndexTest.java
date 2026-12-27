package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * BC-T084: 채택한 시작한 방송 조회 인덱스의 회귀 검증(BC-D083). {@code BroadcastPublicListOrderIndexTest}(BC-T081)와 같은 방식으로, 대표 분포에서
 * Repository가 만든 SQL을 한 연결에서 반복 실행한 뒤 {@code pg_prepared_statements}로 <b>실제로 선택된 계획</b>을 판정하고 정렬(Sort)이 없는지
 * 단언한다. 인덱스 이름·계획 전체를 고정하지 않고 플래너를 강제하는 설정으로 판정하지 않는다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.broadcast.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({BroadcastInfoRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class BroadcastStartedOrderIndexTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final int LIMIT = 100;
    /** pgjdbc 기본 prepareThreshold(5) 뒤 서버 쪽 문장이 되고, PostgreSQL이 custom 5회 뒤 generic을 고려할 만큼 반복한다. */
    private static final int EXECUTIONS = 12;
    private static final Instant BEFORE = Instant.parse("2027-01-01T00:00:00Z");

    @Autowired
    private BroadcastInfoRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void insertRepresentativeDistribution() {
        StartedOrderFixture.insert(jdbc, 50_000);
        jdbc.execute("ANALYZE broadcasts");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
    }

    /** 시작 시각은 2026-12-01T00:00:00Z부터 5만 초에 고르게 퍼져 있다. 중간은 2만 5천 초, 후반은 4만 7천 5백 초 뒤다. */
    @ParameterizedTest
    @CsvSource({"최초, 1970-01-01T00:00:00Z", "중간, 2026-12-01T06:56:40Z", "후반, 2026-12-01T13:11:40Z"})
    void 반복_실행_때_선택되는_계획에서_정렬하지_않는다(String name, Instant after) {
        CapturedSql.clear();
        assertThat(repository.findStarted(after, 0, BEFORE, LIMIT)).hasSize(LIMIT);
        String sql = CapturedSql.broadcastQueries().get(0);

        String chosen = jdbc.execute((ConnectionCallback<String>) connection -> chosenPlan(connection, name, sql, after));

        assertThat(chosen).as("선택된 계획%n%s", chosen).doesNotContain("Sort  (");
    }

    private static String chosenPlan(Connection connection, String name, String sql, Instant after) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            StartedOrderFixture.bind(statement, after, 0, BEFORE, LIMIT);
            for (int run = 0; run < EXECUTIONS; run++) {
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        // 결과를 끝까지 읽어 실행을 마친다
                    }
                }
            }
            boolean generic = usesGenericPlan(connection);
            String customPlan = customPlan(connection, sql, after);
            String genericPlan = genericPlan(connection, sql, after);
            System.out.printf("[BC-T084 회귀] %s 선택=%s%n[custom]%n%s%n[generic]%n%s%n", name,
                    generic ? "generic" : "custom", customPlan, genericPlan);
            return generic ? genericPlan : customPlan;
        }
    }

    private static boolean usesGenericPlan(Connection connection) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement("SELECT generic_plans FROM pg_prepared_statements "
                + "WHERE statement ILIKE 'select%from broadcasts%order by%started_at%'");
                ResultSet row = query.executeQuery()) {
            assertThat(row.next()).as("반복 실행한 문장이 서버 쪽 prepared statement가 되어야 한다").isTrue();
            return row.getLong(1) > 0;
        }
    }

    private static String customPlan(Connection connection, String sql, Instant after) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("EXPLAIN " + sql)) {
            StartedOrderFixture.bind(statement, after, 0, BEFORE, LIMIT);
            return lines(statement.executeQuery());
        }
    }

    /** generic 계획은 이 연결에서 계획을 보여 줄 때만 강제하고 곧바로 되돌린다. 판정은 위의 실제 실행 횟수로 한다. */
    private static String genericPlan(Connection connection, String sql, Instant after) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PREPARE started_order (timestamptz, timestamptz, timestamptz, bigint, int) AS " + numbered(sql));
            try {
                statement.execute("SET plan_cache_mode = force_generic_plan");
                return lines(statement.executeQuery("EXPLAIN EXECUTE started_order('%s', '%s', '%s', 0, %d)"
                        .formatted(after, BEFORE, after, LIMIT)));
            } finally {
                statement.execute("RESET plan_cache_mode");
                statement.execute("DEALLOCATE started_order");
            }
        }
    }

    private static String lines(ResultSet rows) throws SQLException {
        try (rows) {
            List<String> lines = new ArrayList<>();
            while (rows.next()) {
                lines.add(rows.getString(1));
            }
            return String.join(System.lineSeparator(), lines);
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
