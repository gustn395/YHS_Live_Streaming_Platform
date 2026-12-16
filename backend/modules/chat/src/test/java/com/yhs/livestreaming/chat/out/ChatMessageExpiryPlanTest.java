package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CH-T028(실행 계획 몫): 실제 삭제 문장이 대상을 {@code ix_chat_messages_created_at}로 고르는지 본다. 대상이 묶음보다 많을 때와 마지막 확인처럼
 * 대상이 없을 때를 모두 보고, 어느 쪽도 테이블 전체를 읽지 않아야 한다. 계획 전문은 출력에 남긴다. 행은 테스트 트랜잭션과 함께 되돌린다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class ChatMessageExpiryPlanTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final int ROWS = 100_000;
    private static final Instant OLDEST = Instant.parse("2026-11-01T00:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @CsvSource({"5000, 1000", "0, 0"})
    @Transactional
    void targetsAreFoundThroughTheCreatedAtIndex(int expired, int deleted) {
        jdbc.update("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, "
                + "created_at) SELECT n % 50, n % 500, gen_random_uuid(), 'TEXT', repeat('가', 30), "
                + "?::timestamptz + n * interval '1 second' FROM generate_series(1, ?) n", Timestamp.from(OLDEST), ROWS);
        jdbc.execute("ANALYZE chat_messages");

        List<String> plan = jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + ChatMessageJpaRepository.DELETE_EXPIRED
                .replace(":cutoff", "'" + OLDEST.plusSeconds(expired) + "'").replace(":limit", "1000"), String.class);

        System.out.println("[expiry-plan] expired=" + expired + "\n" + String.join("\n", plan));
        assertThat(plan).anyMatch(line -> line.contains("Index Scan using ix_chat_messages_created_at"))
                .noneMatch(line -> line.contains("Seq Scan"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages", Integer.class)).isEqualTo(ROWS - deleted);
    }
}
