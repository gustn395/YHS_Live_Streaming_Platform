package com.yhs.livestreaming.comment.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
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

        assertThat(plan).contains("ix_comments_broadcast_id_created_at_id").doesNotContain("Sort");
    }
}
