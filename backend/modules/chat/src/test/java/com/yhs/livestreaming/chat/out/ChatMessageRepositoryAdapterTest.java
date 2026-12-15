package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.chat.domain.MessageType;
import com.yhs.livestreaming.chat.domain.RetryMatch;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CH-T001: 저장소 Adapter. 저장·재조회 왕복(시간 정밀도), 멱등 키 조회(CH-D007), 논리 삭제된 메시지의 재전송 판정과 본문 미노출
 * (CH-D007 (3)), 호출자 트랜잭션 필수(CH-D008). CH-T024(CH-D034): 조건부 논리 삭제. 각 트랜잭션이 커밋되도록 테스트 트랜잭션을 끈다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatMessageRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-13T09:00:00.123456789Z");
    private static final UUID CLIENT_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM chat_messages");
    }

    private ChatMessage append(ChatMessage message) {
        return new TransactionTemplate(transactionManager).execute(status -> repository.append(message));
    }

    private static ChatMessage text(long broadcastId, String content) {
        return ChatMessage.text(broadcastId, 20L, CLIENT_ID, MessageContent.of(content), T0);
    }

    @Test
    void appendIssuesIdAndRoundTrips() {
        ChatMessage saved = append(text(10L, "안녕하세요"));

        assertThat(saved.getId()).isNotNull();
        ChatMessage found = repository.findById(saved.getId()).orElseThrow();
        assertThat(found.getBroadcastId()).isEqualTo(10L);
        assertThat(found.getSenderId()).isEqualTo(20L);
        assertThat(found.getClientMessageId()).isEqualTo(CLIENT_ID);
        assertThat(found.getMessageType()).isEqualTo(MessageType.TEXT);
        assertThat(found.visibleContent()).contains("안녕하세요");
        assertThat(found.getCreatedAt()).isEqualTo(Instant.parse("2026-12-13T09:00:00.123456Z"));
    }

    @Test
    void findsBySenderAndClientMessageId() {
        ChatMessage saved = append(text(10L, "a"));

        assertThat(repository.findBySenderAndClientMessageId(20L, CLIENT_ID)).get()
                .extracting(ChatMessage::getId).isEqualTo(saved.getId());
        assertThat(repository.findBySenderAndClientMessageId(21L, CLIENT_ID)).isEmpty();
        assertThat(repository.findBySenderAndClientMessageId(20L, UUID.randomUUID())).isEmpty();
    }

    @Test
    void appendRequiresCallerTransaction() {
        assertThatThrownBy(() -> repository.append(text(10L, "a")))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages", Long.class)).isZero();
    }

    @Test
    void lockBroadcastRequiresCallerTransaction() {
        assertThatThrownBy(() -> repository.lockBroadcast(10L))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private boolean markDeleted(long broadcastId, long messageId, Instant deletedAt) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager)
                .execute(status -> repository.markDeleted(broadcastId, messageId, deletedAt)));
    }

    @Test
    void markDeletedChangesOnlyDeletedAtOnceAndKeepsFirstTime() {
        ChatMessage saved = append(text(10L, "지울 메시지"));
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM chat_messages");
        Instant first = Instant.parse("2026-12-13T10:00:00.000001Z");

        assertThat(markDeleted(10L, saved.getId(), first)).isTrue();
        assertThat(markDeleted(10L, saved.getId(), first.plusSeconds(60))).isFalse();

        Map<String, Object> after = jdbc.queryForMap("SELECT * FROM chat_messages");
        assertThat(((java.sql.Timestamp) after.get("deleted_at")).toInstant()).isEqualTo(first);
        before.remove("deleted_at");
        after.remove("deleted_at");
        assertThat(after).isEqualTo(before);
    }

    @Test
    void markDeletedDoesNotTouchOtherBroadcastOrMissingMessage() {
        ChatMessage saved = append(text(10L, "a"));

        assertThat(markDeleted(11L, saved.getId(), T0)).isFalse();
        assertThat(markDeleted(10L, saved.getId() + 1, T0)).isFalse();

        assertThat(repository.findById(saved.getId()).orElseThrow().isDeleted()).isFalse();
    }

    @Test
    void markDeletedRequiresCallerTransaction() {
        assertThatThrownBy(() -> repository.markDeleted(10L, 1L, T0))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void deletedMessageIsMatchedButNeverExposesContent() {
        ChatMessage saved = append(text(10L, "지운 메시지"));
        jdbc.update("UPDATE chat_messages SET deleted_at = ? WHERE id = ?", java.sql.Timestamp.from(T0),
                saved.getId());

        ChatMessage found = repository.findBySenderAndClientMessageId(20L, CLIENT_ID).orElseThrow();

        assertThat(found.isDeleted()).isTrue();
        assertThat(found.visibleContent()).isEmpty();
        assertThat(found.matchRetry(10L, MessageContent.of("지운 메시지"))).isEqualTo(RetryMatch.SAME);
        assertThat(found.matchRetry(10L, MessageContent.of("다른 메시지"))).isEqualTo(RetryMatch.CONFLICT);
        assertThat(found.toString()).doesNotContain("지운 메시지");
    }
}
