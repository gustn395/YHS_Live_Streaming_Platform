package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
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
 * 기록 조회 쿼리(CH-D012·CH-D013): messageId 내림차순, before 미만, 논리 삭제·만료 제외를 DB 조건으로 거른 뒤 limit, 방송 격리,
 * 만료 경계(마이크로초), 페이지 사이 새 메시지. 이후 방향 조회(CH-D040, CH-T025)는 오름차순·after 초과를 본다. CH-T002·CH-T003(CH-W03 몫)·CH-T004(조회 몫). 실제 PostgreSQL로 검증한다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatMessageHistoryQueryTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long BROADCAST = 10L;
    private static final long OTHER_BROADCAST = 11L;
    /** 만료 기준 시각. 모든 메시지는 이보다 뒤(만료 전)에 만든다. 경계 테스트만 앞뒤 1µs를 쓴다. */
    private static final Instant CUTOFF = Instant.parse("2026-11-14T09:00:00.000000Z");
    private static final Instant FRESH = CUTOFF.plus(1, ChronoUnit.DAYS);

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

    private long append(long broadcastId, Instant createdAt) {
        ChatMessage message = ChatMessage.text(broadcastId, 20L, UUID.randomUUID(), MessageContent.of("메시지"), createdAt);
        return new TransactionTemplate(transactionManager).execute(status -> repository.append(message)).getId();
    }

    private List<Long> appendMany(long broadcastId, int count) {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(append(broadcastId, FRESH));
        }
        return ids;
    }

    private void markDeleted(long id) {
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id = ?", id);
    }

    private List<Long> history(Long before, int limit) {
        return repository.findHistory(BROADCAST, before, CUTOFF, limit).stream().map(ChatMessage::getId).toList();
    }

    private List<Long> historyAfter(long after, int limit) {
        return repository.findHistoryAfter(BROADCAST, after, CUTOFF, limit).stream().map(ChatMessage::getId).toList();
    }

    @Test
    void returnsNewestFirstUpToLimit() {
        List<Long> ids = appendMany(BROADCAST, 5);

        assertThat(history(null, 3)).containsExactly(ids.get(4), ids.get(3), ids.get(2));
    }

    @Test
    void beforeIsExclusive() {
        List<Long> ids = appendMany(BROADCAST, 5);

        assertThat(history(ids.get(3), 10)).containsExactly(ids.get(2), ids.get(1), ids.get(0));
    }

    @Test
    void excludesDeletedBeforeApplyingLimit() {
        List<Long> ids = appendMany(BROADCAST, 5);
        markDeleted(ids.get(4));
        markDeleted(ids.get(2));

        // limit은 제외 뒤의 건수다: 삭제 2건을 건너뛰고 남은 3건이 모두 나온다
        assertThat(history(null, 3)).containsExactly(ids.get(3), ids.get(1), ids.get(0));
    }

    @Test
    void expiredBoundaryIsExclusiveAtMicrosecond() {
        long before = append(BROADCAST, CUTOFF.minus(1, ChronoUnit.MICROS));
        long exact = append(BROADCAST, CUTOFF);
        long after = append(BROADCAST, CUTOFF.plus(1, ChronoUnit.MICROS));

        List<Long> found = history(null, 10);

        assertThat(found).containsExactly(after).doesNotContain(exact, before);
    }

    @Test
    void excludesExpiredBeforeApplyingLimit() {
        long oldest = append(BROADCAST, FRESH);
        long expired = append(BROADCAST, CUTOFF);
        long newest = append(BROADCAST, FRESH);

        // 만료 행이 중간에 있어도 limit 2에 두 유효 행이 모두 들어온다
        assertThat(history(null, 2)).containsExactly(newest, oldest).doesNotContain(expired);
    }

    @Test
    void doesNotMixOtherBroadcast() {
        long mine = append(BROADCAST, FRESH);
        append(OTHER_BROADCAST, FRESH);

        assertThat(history(null, 10)).containsExactly(mine);
    }

    @Test
    void newMessageBetweenPagesCausesNoDuplicateOrGap() {
        List<Long> ids = appendMany(BROADCAST, 5);

        List<Long> first = history(null, 2);
        long cursor = first.get(first.size() - 1);
        long arrived = append(BROADCAST, FRESH);
        List<Long> second = history(cursor, 10);

        List<Long> walked = new ArrayList<>(first);
        walked.addAll(second);
        assertThat(walked).containsExactly(ids.get(4), ids.get(3), ids.get(2), ids.get(1), ids.get(0))
                .doesNotContain(arrived);
    }

    // ---- 이후 방향(CH-D040, CH-T025)

    @Test
    void afterIsExclusiveAndOldestFirstUpToLimit() {
        List<Long> ids = appendMany(BROADCAST, 5);

        assertThat(historyAfter(ids.get(0), 3)).containsExactly(ids.get(1), ids.get(2), ids.get(3));
        assertThat(historyAfter(0, 10)).containsExactlyElementsOf(ids);
        assertThat(historyAfter(ids.get(4), 10)).isEmpty();
        assertThat(historyAfter(Long.MAX_VALUE, 10)).isEmpty();
    }

    @Test
    void afterExcludesDeletedExpiredAndOtherBroadcastBeforeApplyingLimit() {
        long start = append(BROADCAST, FRESH);
        markDeleted(append(BROADCAST, FRESH));
        append(BROADCAST, CUTOFF); // 정확히 기준 시각이면 만료
        append(OTHER_BROADCAST, FRESH);
        long boundary = append(BROADCAST, CUTOFF.plus(1, ChronoUnit.MICROS));
        long last = append(BROADCAST, FRESH);

        // 제외 대상 3건이 사이에 있어도 limit 2에 유효 행 두 건이 들어온다
        assertThat(historyAfter(start, 2)).containsExactly(boundary, last);
    }
}
