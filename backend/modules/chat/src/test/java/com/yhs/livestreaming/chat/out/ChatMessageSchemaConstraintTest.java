package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CH-T001·CH-T055: Flyway 스키마 제약. 엔티티를 거치지 않고 SQL로 넣어 DB가 스스로 막는지 본다. 유형별 필수 값(CH-D071), 작성자 필수,
 * 멱등 UNIQUE(CH-D007·CH-D071), ID 명시 삽입 금지·시퀀스 CACHE 1(CH-D008), 닉네임 컬럼·다른 모듈로 가는 FK 없음(CH-D009·CH-D071),
 * 조회·만료 인덱스.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class ChatMessageSchemaConstraintTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-13T09:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM chat_messages");
    }

    private void insert(Long senderId, UUID clientMessageId, String type, String content) {
        jdbc.update("""
                INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at)
                VALUES (10, ?, ?, ?, ?, ?)
                """, senderId, clientMessageId, type, content, Timestamp.from(T0));
    }

    private void insertDonation(UUID clientMessageId, String content, Long donationId, Long amount) {
        insertAny("DONATION", clientMessageId, content, donationId, amount);
    }

    private void insertAny(String type, UUID clientMessageId, String content, Long donationId, Long amount) {
        jdbc.update("""
                INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content,
                    donation_id, donation_amount, created_at)
                VALUES (10, 20, ?, ?, ?, ?, ?, ?)
                """, clientMessageId, type, content, donationId, amount, Timestamp.from(T0));
    }

    private static String sqlState(Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof SQLException e) {
                return e.getSQLState();
            }
        }
        return null;
    }

    private String stateOf(Runnable action) {
        try {
            action.run();
            return "OK";
        } catch (RuntimeException e) {
            return sqlState(e);
        }
    }

    @Test
    void acceptsTextMessage() {
        assertThatCode(() -> insert(20L, UUID.randomUUID(), "TEXT", "안녕하세요")).doesNotThrowAnyException();
    }

    @Test
    void requiresSenderAndClientMessageId() {
        assertThat(stateOf(() -> insert(null, UUID.randomUUID(), "TEXT", "a"))).isEqualTo("23502");
        assertThat(stateOf(() -> insert(20L, null, "TEXT", "a"))).isEqualTo("23514");
    }

    @Test
    void rejectsUnknownType() {
        assertThat(stateOf(() -> insert(20L, UUID.randomUUID(), "SYSTEM", "a"))).isEqualTo("23514");
    }

    @Test
    void textRequiresContentAndHasNoDonationValues() { // CH-T055 (1)
        assertThat(stateOf(() -> insert(20L, UUID.randomUUID(), "TEXT", null))).isEqualTo("23514");
        assertThat(stateOf(() -> insertAny("TEXT", UUID.randomUUID(), "a", 1L, null))).isEqualTo("23514");
        assertThat(stateOf(() -> insertAny("TEXT", UUID.randomUUID(), "a", null, 1000L))).isEqualTo("23514");
    }

    @Test
    void acceptsDonationWithOrWithoutContent() { // CH-T055 (2)
        assertThat(stateOf(() -> insertDonation(null, "응원합니다", 1L, 1000L))).isEqualTo("OK");
        assertThat(stateOf(() -> insertDonation(null, null, 2L, 1L))).isEqualTo("OK");
    }

    @Test
    void donationRequiresValidIdAndAmountAndNoClientMessageId() { // CH-T055 (1)
        assertThat(stateOf(() -> insertDonation(null, "a", null, 1000L))).isEqualTo("23514");
        assertThat(stateOf(() -> insertDonation(null, "a", 0L, 1000L))).isEqualTo("23514");
        assertThat(stateOf(() -> insertDonation(null, "a", 1L, null))).isEqualTo("23514");
        assertThat(stateOf(() -> insertDonation(null, "a", 1L, 0L))).isEqualTo("23514");
        assertThat(stateOf(() -> insertDonation(UUID.randomUUID(), "a", 1L, 1000L))).isEqualTo("23514");
        assertThat(stateOf(() -> insertDonation(null, "", 1L, 1000L))).isEqualTo("23514");
    }

    @Test
    void donationIdIsUnique() {
        insertDonation(null, "a", 1L, 1000L);

        assertThat(stateOf(() -> insertDonation(null, "b", 1L, 2000L))).isEqualTo("23505");
    }

    @Test
    void hasNoForeignKeyToOtherModules() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conrelid = 'chat_messages'::regclass "
                + "AND contype = 'f'", Long.class)).isZero();
    }

    @Test
    void rejectsEmptyContentAndMoreThan300Characters() {
        assertThat(stateOf(() -> insert(20L, UUID.randomUUID(), "TEXT", ""))).isEqualTo("23514");
        assertThat(stateOf(() -> insert(20L, UUID.randomUUID(), "TEXT", "가".repeat(301)))).isEqualTo("22001");
        assertThat(stateOf(() -> insert(20L, UUID.randomUUID(), "TEXT", "가".repeat(300)))).isEqualTo("OK");
    }

    @Test
    void clientMessageIdIsUniquePerSender() {
        UUID clientId = UUID.randomUUID();
        insert(20L, clientId, "TEXT", "a");

        assertThat(stateOf(() -> insert(20L, clientId, "TEXT", "a"))).isEqualTo("23505");
        assertThat(stateOf(() -> insert(21L, clientId, "TEXT", "a"))).isEqualTo("OK");
    }

    @Test
    void rejectsExplicitId() {
        assertThat(stateOf(() -> jdbc.update("""
                INSERT INTO chat_messages (id, broadcast_id, sender_id, client_message_id, message_type, content, created_at)
                VALUES (1000, 10, 20, ?, 'TEXT', 'a', ?)
                """, UUID.randomUUID(), Timestamp.from(T0)))).isEqualTo("428C9");
    }

    @Test
    void idIsGeneratedAlwaysWithSequenceCacheOne() {
        assertThat(jdbc.queryForObject("""
                SELECT identity_generation FROM information_schema.columns
                WHERE table_name = 'chat_messages' AND column_name = 'id'
                """, String.class)).isEqualTo("ALWAYS");
        assertThat(jdbc.queryForObject("""
                SELECT s.seqcache FROM pg_sequence s
                WHERE s.seqrelid = pg_get_serial_sequence('chat_messages', 'id')::regclass
                """, Long.class)).isEqualTo(1L);
    }

    @Test
    void hasNoNicknameOrUpdatedAtColumns() {
        List<String> columns = jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_name = 'chat_messages'
                """, String.class);

        assertThat(columns).containsExactlyInAnyOrder("id", "broadcast_id", "sender_id", "client_message_id",
                "message_type", "content", "donation_id", "donation_amount", "created_at", "deleted_at");
    }

    @Test
    void hasHistoryAndExpiryIndexes() {
        List<String> definitions = jdbc.queryForList("""
                SELECT indexdef FROM pg_indexes WHERE tablename = 'chat_messages'
                """, String.class);

        assertThat(definitions).anySatisfy(d -> assertThat(d).contains("(broadcast_id, id)"));
        assertThat(definitions).anySatisfy(d -> assertThat(d).contains("(created_at)"));
        assertThat(definitions).anySatisfy(d -> assertThat(d).contains("UNIQUE").contains("(sender_id, client_message_id)"));
    }
}
