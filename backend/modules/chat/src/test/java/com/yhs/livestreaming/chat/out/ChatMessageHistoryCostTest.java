package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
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
 * 기록 조회가 필요한 것보다 훨씬 많은 행을 읽지 않는지 본다: 조용해진 큰 방송, 통계가 낡은 진행 중 방송의 재연결 복구(CH-D069). 실제 Repository 조회가 읽은 행 수를 PostgreSQL이 이
 * 트랜잭션에 대해 센 값으로 확인한다. 실행 계획의 모양이나 인덱스 이름은 고정하지 않고 플래너 설정도 바꾸지 않는다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatMessageHistoryCostTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long QUIET = 1L;
    private static final long BUSY = 1_000L;
    private static final Instant CUTOFF = Instant.parse("2026-11-01T00:00:00Z");
    /** 응답에 필요한 행보다 넉넉하고, 다른 방송을 훑을 때(수만 행)보다 훨씬 작다. */
    private static final long ROWS_LIMIT = 1_000;

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    /** 다른 방송 2만 건 → 조용한 방송 3만 건 → 다른 방송 4만 건 순으로 저장한다. */
    @BeforeEach
    void seed() {
        insert("2 + n % 500", 20_000);
        insert("1", 30_000);
        insert("2 + n % 500", 40_000);
        jdbc.execute("ANALYZE chat_messages");
    }

    private void insert(String broadcast, int rows) {
        jdbc.update("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at) "
                + "SELECT " + broadcast + ", n % 100, gen_random_uuid(), 'TEXT', '메시지', '2026-12-01T00:00:00Z' "
                + "FROM generate_series(1, ?) n", rows);
    }

    @Test
    void latestPageDoesNotScanNewerMessagesOfOtherBroadcasts() {
        assertReads(30, () -> repository.findHistory(QUIET, null, CUTOFF, 30));
    }

    /** 재연결 복구(FE-D167 (2)): 남은 메시지가 요청 건수보다 적어도 테이블 끝까지 가지 않는다. */
    @Test
    void recoveryAfterTheLastMessagesDoesNotScanToTheEnd() {
        long after = lastId() - 30;
        assertReads(30, () -> repository.findHistoryAfter(QUIET, after, CUTOFF, 101));
    }

    @Test
    void oldestPageDoesNotScanOlderMessagesOfOtherBroadcasts() {
        long before = lastId() - 30_000 + 11;
        assertReads(10, () -> repository.findHistory(QUIET, before, CUTOFF, 31));
    }

    /**
     * 통계를 모은 뒤 쌓인 2만 건의 앞쪽부터 복구한다. 플래너가 커서 뒤를 몇 건뿐이라고 보고, 뒤쪽을 모두 읽어 정렬한 뒤 limit을 적용하는 계획을
     * 고르면 여기서 걸린다. 같은 문장을 여러 번 실행하면 준비된 문장과 일반 계획으로 바뀔 수 있어 되풀이해 본다.
     */
    @Test
    void recoveryFarBehindWithStaleStatisticsStopsAtTheLimit() {
        String mixed = "CASE WHEN n % 5 = 0 THEN " + BUSY + " ELSE 2 + n % 499 END";
        insert(mixed, 110_000);
        jdbc.execute("ANALYZE chat_messages"); // 이 방송이 통계에 있어야 문제였던 계획이 나온다
        long after = jdbc.queryForObject("SELECT max(id) FROM chat_messages", Long.class);
        insert(mixed, 20_000); // 자동 ANALYZE 기준(10%)보다 적다

        for (int i = 0; i < 12; i++) {
            assertReads(BUSY, 101, () -> repository.findHistoryAfter(BUSY, after, CUTOFF, 101));
        }
    }

    private long lastId() {
        return jdbc.queryForObject("SELECT max(id) FROM chat_messages WHERE broadcast_id = ?", Long.class, QUIET);
    }

    private void assertReads(int expected, Supplier<List<ChatMessage>> query) {
        assertReads(QUIET, expected, query);
    }

    private void assertReads(long broadcastId, int expected, Supplier<List<ChatMessage>> query) {
        long before = rowsRead();
        List<ChatMessage> found = query.get();
        long read = rowsRead() - before;

        assertThat(found).hasSize(expected).allMatch(message -> message.getBroadcastId() == broadcastId);
        assertThat(read).as("조회가 읽은 행 수").isLessThanOrEqualTo(ROWS_LIMIT);
    }

    private long rowsRead() {
        return jdbc.queryForObject("SELECT seq_tup_read + idx_tup_fetch FROM pg_stat_xact_user_tables "
                + "WHERE relname = 'chat_messages'", Long.class);
    }
}
