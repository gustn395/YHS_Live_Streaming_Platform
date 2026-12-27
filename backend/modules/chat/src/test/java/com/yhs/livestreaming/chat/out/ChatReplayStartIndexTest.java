package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CH-T061 (3): 채택한 시작 위치 인덱스의 회귀 검증(CH-D082 (9)). 큰 방송의 뒤쪽 시작 위치를 찾을 때 앞의 메시지를 테이블에서 읽지 않는지, PostgreSQL이 센
 * 행 수로 본다. 인덱스 이름이나 계획 모양은 고정하지 않는다. VACUUM이 끝난 데이터에만 해당한다(regression-log 5.1절).
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatReplayStartIndexTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long BIG = 1L;
    private static final int BIG_MESSAGES = 30_000;
    private static final Instant BASE = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-11-01T00:00:00Z");
    private static final long ROWS_LIMIT = 100;

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    /** 큰 방송은 1초에 한 건이고, 다른 방송 3만 건과 번갈아 저장된다. */
    @BeforeEach
    void seed() {
        jdbc.execute("TRUNCATE chat_messages");
        jdbc.update("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at) "
                + "SELECT CASE WHEN n % 2 = 0 THEN 1 ELSE 2 + n % 499 END, n % 100, gen_random_uuid(), 'TEXT', '메시지', "
                + "?::timestamptz + (n / 2) * interval '1 second' FROM generate_series(0, ?) n", BASE.toString(), BIG_MESSAGES * 2 - 1);
        jdbc.execute("VACUUM (ANALYZE) chat_messages");
    }

    @Test
    void 뒤쪽_시작_위치를_찾을_때_앞의_메시지를_테이블에서_읽지_않는다() {
        Instant late = BASE.plusSeconds(BIG_MESSAGES * 95L / 100);
        Long expected = jdbc.queryForObject("SELECT min(id) FROM chat_messages WHERE broadcast_id = ? AND created_at >= ?::timestamptz",
                Long.class, BIG, late.toString());

        assertStart(late, expected);
        assertStart(BASE.plusSeconds(BIG_MESSAGES), null); // 마지막 메시지 이후
    }

    /** 같은 문장을 되풀이하면 준비된 문장과 일반 계획으로 바뀔 수 있어 여러 번 본다. */
    private void assertStart(Instant from, Long expected) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (int i = 0; i < 12; i++) {
                long before = rowsRead();
                Long found = repository.findFirstVisibleIdFrom(BIG, from, CUTOFF).orElse(null);

                assertThat(found).isEqualTo(expected);
                assertThat(rowsRead() - before).as("테이블에서 읽은 행 수").isLessThanOrEqualTo(ROWS_LIMIT);
            }
        });
    }

    private long rowsRead() {
        return jdbc.queryForObject("SELECT seq_tup_read + idx_tup_fetch FROM pg_stat_xact_user_tables "
                + "WHERE relname = 'chat_messages'", Long.class);
    }
}
