package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T042: 공개 목록 성능 측정(BC-D034). 1만 건 Fixture(4가지 상태·논리 삭제 포함)를 커밋하고 ANALYZE한 뒤, Repository를 실제로
 * 호출해 Hibernate가 만든 Content·Count SQL을 모으고 그 SQL 그대로 {@code EXPLAIN (ANALYZE, BUFFERS)}를 실행해 출력한다.
 * 출력은 regression-log에 옮긴다. 결과 건수만 단언하고 시간 상한·인덱스 사용은 단언하지 않는다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.broadcast.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({BroadcastRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class BroadcastPublicListPlanTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final int SIZE = 20;
    private static final String KEYWORD = "Java";

    @Autowired
    private BroadcastRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
    }

    /**
     * 1~1000 LIVE, 1001~1500 INTERRUPTED, 1501~5500 READY(1501~2000 삭제), 5501~10000 ENDED(5501~6000 삭제).
     * 10건 중 1건(i % 10 = 3)의 제목에 "Java"가 들어간다. startedAt은 id 순서와 섞이게 흩뜨린다.
     */
    private void insertFixture() {
        jdbc.update("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT (i % 500) + 1,
                       CASE WHEN i % 10 = 3 THEN 'Java 라이브 ' || i ELSE '방송 ' || i END,
                       md5(i::text),
                       s.status,
                       CASE WHEN s.status = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s.status = 'READY' THEN NULL ELSE s.started END,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '60 seconds' END,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '240 seconds' END,
                       CASE WHEN s.status = 'ENDED' THEN s.started + interval '1 hour' END,
                       CASE WHEN i BETWEEN 1501 AND 2000 OR i BETWEEN 5501 AND 6000 THEN s.started END,
                       0,
                       TIMESTAMPTZ '2026-11-01 00:00:00+00' + i * interval '1 second',
                       TIMESTAMPTZ '2026-11-01 00:00:00+00' + i * interval '1 second'
                FROM generate_series(1, 10000) AS i
                CROSS JOIN LATERAL (SELECT
                       CASE WHEN i <= 1000 THEN 'LIVE' WHEN i <= 1500 THEN 'INTERRUPTED'
                            WHEN i <= 5500 THEN 'READY' ELSE 'ENDED' END AS status,
                       TIMESTAMPTZ '2026-12-01 00:00:00+00' + ((i * 7919) % 10000) * interval '1 second' AS started) s
                """);
        jdbc.execute("ANALYZE broadcasts");
    }

    private List<String> distribution() {
        return jdbc.query("SELECT status, deleted_at IS NOT NULL AS deleted, count(*) FROM broadcasts "
                        + "GROUP BY 1, 2 ORDER BY 1, 2",
                (rs, n) -> rs.getString(1) + (rs.getBoolean(2) ? "(삭제)" : "") + "=" + rs.getLong(3));
    }

    /** 바인딩 값을 순서대로 넣고 실제 생성 SQL 앞에 EXPLAIN (ANALYZE, BUFFERS)만 붙여 실행한다. */
    private List<String> explain(String sql, List<Object> binds) {
        assertThat(sql.chars().filter(c -> c == '?').count()).as("자리표시자 수 = 바인딩 수: %s", sql)
                .isEqualTo(binds.size());
        return jdbc.query("EXPLAIN (ANALYZE, BUFFERS) " + sql, ps -> {
            for (int i = 0; i < binds.size(); i++) {
                ps.setObject(i + 1, binds.get(i));
            }
        }, (rs, n) -> rs.getString(1));
    }

    private record Captured(String content, String count) {
    }

    private Captured captureSql(String keyword, int page) {
        CapturedSql.clear();
        repository.findPublic(keyword, page, SIZE);
        String content = null;
        String count = null;
        for (String sql : CapturedSql.broadcastQueries()) {
            if (sql.toLowerCase().contains("count(")) {
                count = sql;
            } else {
                content = sql;
            }
        }
        return new Captured(content, count);
    }

    private static List<Object> contentBinds(String pattern, int offset) {
        List<Object> binds = new ArrayList<>();
        if (pattern != null) {
            binds.add(pattern);
        }
        if (offset > 0) {
            binds.add(offset);
        }
        binds.add(SIZE);
        return binds;
    }

    private static void print(String label, int offset, String sql, List<Object> binds, List<String> plan) {
        System.out.println("[BC-T042] " + label + " offset=" + offset + " binds=" + binds);
        System.out.println("[BC-T042] SQL: " + sql);
        plan.forEach(line -> System.out.println("[BC-T042]   " + line));
    }

    @Test
    void measuresContentAndCountQueriesOnTenThousandRows() {
        insertFixture();
        System.out.println("[BC-T042] Fixture 분포: " + distribution());

        Page<Broadcast> first = repository.findPublic(null, 0, SIZE);
        Page<Broadcast> searched = repository.findPublic(KEYWORD, 0, SIZE);
        long publicTotal = first.getTotalElements();
        int deepPage = (int) ((publicTotal - 1) / SIZE);
        int deepOffset = deepPage * SIZE;
        Page<Broadcast> deep = repository.findPublic(null, deepPage, SIZE);
        System.out.println("[BC-T042] 공개 목록 건수=" + publicTotal + ", 검색 '" + KEYWORD + "' 일치 건수="
                + searched.getTotalElements() + ", 깊은 페이지=" + deepPage + "(offset " + deepOffset + ", "
                + deep.getNumberOfElements() + "건)");

        assertThat(publicTotal).isEqualTo(1500);
        assertThat(searched.getTotalElements()).isEqualTo(150);
        assertThat(first.getContent()).hasSize(SIZE);
        assertThat(deep.getContent()).hasSize((int) (publicTotal - deepOffset));

        Captured firstSql = captureSql(null, 0);
        Captured searchSql = captureSql(KEYWORD, 0);
        Captured deepSql = captureSql(null, deepPage);
        assertThat(firstSql.count()).as("첫 페이지 Count SQL").isNotNull();
        assertThat(searchSql.count()).as("검색 Count SQL").isNotNull();
        String pattern = "%" + KEYWORD + "%";

        List<String> plans = new ArrayList<>();
        record Case(String label, String sql, List<Object> binds, int offset) {
        }
        List<Case> cases = List.of(
                new Case("첫 페이지 Content", firstSql.content(), contentBinds(null, 0), 0),
                new Case("첫 페이지 Count", firstSql.count(), List.of(), 0),
                new Case("검색 Content", searchSql.content(), contentBinds(pattern, 0), 0),
                new Case("검색 Count", searchSql.count(), List.of(pattern), 0),
                new Case("깊은 페이지 Content", deepSql.content(), contentBinds(null, deepOffset), deepOffset),
                // 마지막 페이지는 Spring Data가 Count를 생략할 수 있어, 같은 필터의 첫 페이지 Count SQL로 잰다
                new Case("깊은 페이지 Count", firstSql.count(), List.of(), deepOffset));
        for (Case c : cases) {
            List<String> plan = explain(c.sql(), c.binds());
            print(c.label(), c.offset(), c.sql(), c.binds(), plan);
            plans.add(String.join("\n", plan));
        }

        assertThat(plans).allSatisfy(plan -> assertThat(plan).contains("Execution Time").contains("Buffers"));
    }
}
