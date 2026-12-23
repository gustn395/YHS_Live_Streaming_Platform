package com.yhs.livestreaming.comment.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** CM-T001·CM-T002: Flyway 스키마(V20261216_1·V20261223_1). 열 타입, 본문 제약, 외래 키 없음(CM-D001), 인덱스 구성(CM-D009, CM-D027)과 목록 인덱스 사용 가능 여부. */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class CommentSchemaTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private JdbcTemplate jdbc;

    /** 테스트 트랜잭션이 롤백되므로 넣은 행은 남지 않는다. 성공이면 "OK", 실패면 SQLSTATE. */
    private String insertContent(String content) {
        try {
            jdbc.update("""
                    INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at)
                    VALUES (10, 20, ?, 0, now(), now())
                    """, content);
            return "OK";
        } catch (DataAccessException e) {
            return ((SQLException) e.getMostSpecificCause()).getSQLState();
        }
    }

    @Test
    void columnsHaveExpectedTypes() {
        Map<String, String> types = jdbc.queryForList("""
                SELECT column_name, data_type || ' ' || is_nullable AS type
                FROM information_schema.columns WHERE table_name = 'comments'
                """).stream().collect(Collectors.toMap(r -> (String) r.get("column_name"), r -> (String) r.get("type")));

        assertThat(types).containsExactlyInAnyOrderEntriesOf(Map.of(
                "id", "bigint NO",
                "broadcast_id", "bigint NO",
                "author_id", "bigint NO",
                "content", "character varying NO",
                "version", "bigint NO",
                "created_at", "timestamp with time zone NO",
                "updated_at", "timestamp with time zone NO",
                "deleted_at", "timestamp with time zone YES"));
    }

    @Test
    void acceptsContentOf1000Characters() {
        assertThat(insertContent("가".repeat(1000))).isEqualTo("OK");
    }

    @Test
    void rejectsContentOf1001Characters() {
        assertThat(insertContent("가".repeat(1001))).isEqualTo("22001");
    }

    @Test
    void rejectsEmptyContent() {
        assertThat(insertContent("")).isEqualTo("23514");
    }

    @Test
    void hasNoForeignKeys() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_constraint WHERE conrelid = 'comments'::regclass AND contype = 'f'
                """, Long.class)).isZero();
    }

    @Test
    void hasOnlyPrimaryKeyAndBroadcastListIndex() {
        List<String> definitions = jdbc.queryForList(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'comments'", String.class);

        assertThat(definitions).hasSize(2);
        assertThat(definitions).anySatisfy(d -> assertThat(d).contains("UNIQUE").endsWith("(id)"));
        assertThat(definitions).anySatisfy(d -> assertThat(d).contains("INDEX ix_comments_visible_broadcast_id_created_at_id ON ")
                .endsWith("(broadcast_id, created_at DESC, id DESC) WHERE (deleted_at IS NULL)"));
    }

    /**
     * 방송별 목록 SQL이 인덱스로 찾고 정렬까지 대신할 수 있는지만 본다. 데이터가 적으면 플래너가 Sequential Scan을 고르는 것이 정상이므로
     * 이 트랜잭션에서만 끈다(SET LOCAL). 성능 검증이 아니다. 실제 목록 쿼리는 {@link CommentListPlanTest}가 본다.
     */
    @Test
    void broadcastListCanUseIndexWithoutSorting() {
        jdbc.execute("SET LOCAL enable_seqscan = off");

        String plan = String.join("\n", jdbc.queryForList("""
                EXPLAIN SELECT id FROM comments
                WHERE broadcast_id = 10 AND deleted_at IS NULL
                ORDER BY created_at DESC, id DESC LIMIT 20
                """, String.class));

        assertThat(plan).contains("ix_comments_visible_broadcast_id_created_at_id").doesNotContain("Sort");
    }
}
