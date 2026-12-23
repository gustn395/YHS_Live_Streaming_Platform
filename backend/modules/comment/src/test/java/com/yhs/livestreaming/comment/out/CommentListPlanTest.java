package com.yhs.livestreaming.comment.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.comment.domain.Comment;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CM-T002(CM-W04 몫): Repository가 실제로 만든 목록 SQL이 방송별 인덱스로 찾고 정렬까지 대신할 수 있는지 본다. 데이터가 적으면 플래너가
 * Sequential Scan을 고르는 것이 정상이므로 이 트랜잭션에서만 끈다(SET LOCAL). 성능 검증이 아니다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.yhs.livestreaming.comment.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CommentRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class CommentListPlanTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private CommentRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void listQueryCanUseTheBroadcastIndexWithoutSorting() {
        CapturedSql.STATEMENTS.clear();
        repository.findVisibleByBroadcast(10L, 0, 20);
        List<String> listQueries = CapturedSql.STATEMENTS.stream().filter(sql -> sql.contains("order by")).toList();
        assertThat(listQueries).hasSize(1);
        assertThat(listQueries.get(0).chars().filter(c -> c == '?').count()).as("방송 ID와 LIMIT").isEqualTo(2);

        jdbc.execute("SET LOCAL enable_seqscan = off");
        String plan = String.join("\n", jdbc.queryForList("EXPLAIN " + listQueries.get(0), String.class, 10L, 20));

        assertThat(plan).contains("ix_comments_visible_broadcast_id_created_at_id").doesNotContain("Sort");
    }

    /**
     * 목록과 전체 수 조회가 지운 댓글을 읽지 않는다(CM-D027). 실제 Repository 조회가 읽은 행 수를 PostgreSQL이 이 트랜잭션에 대해 센 값으로
     * 본다. 플래너 설정은 바꾸지 않고 실행 계획의 모양도 고정하지 않는다.
     */
    @Test
    void listAndCountDoNotReadDeletedComments() {
        jdbc.update("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at, deleted_at) "
                + "SELECT 1 + n % 40, 1, '댓글', 0, t, t, CASE WHEN n / 40 % 2 = 0 THEN t END FROM (SELECT n, "
                + "'2026-12-01T00:00:00Z'::timestamptz + n * interval '1 second' t FROM generate_series(0, 39999) n) s");
        jdbc.execute("ANALYZE comments");
        long before = rowsRead();

        Page<Comment> page = repository.findVisibleByBroadcast(10L, 0, 20);

        assertThat(page.getTotalElements()).isEqualTo(500);
        assertThat(page.getContent()).hasSize(20);
        assertThat(rowsRead() - before).as("목록 20건 + 전체 수 500건").isLessThanOrEqualTo(520);
    }

    private long rowsRead() {
        return jdbc.queryForObject("SELECT seq_tup_read + idx_tup_fetch FROM pg_stat_xact_user_tables "
                + "WHERE relname = 'comments'", Long.class);
    }
}
