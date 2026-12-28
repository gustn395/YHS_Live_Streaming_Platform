package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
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

    // ---- 시각 기준 시작 위치(CH-D080, CH-T059)

    private Long firstFrom(Instant from) {
        return repository.findFirstVisibleIdFrom(BROADCAST, from, CUTOFF).orElse(null);
    }

    @Test
    void firstVisibleIdFromIncludesTheSameMicrosecond() {
        append(BROADCAST, FRESH.minus(1, ChronoUnit.MICROS));
        long exact = append(BROADCAST, FRESH);
        long later = append(BROADCAST, FRESH.plus(1, ChronoUnit.MICROS));

        assertThat(firstFrom(FRESH)).isEqualTo(exact);
        assertThat(firstFrom(FRESH.plus(1, ChronoUnit.MICROS))).isEqualTo(later);
        assertThat(firstFrom(FRESH.plus(2, ChronoUnit.MICROS))).isNull();
    }

    @Test
    void firstVisibleIdFromSkipsDeletedExpiredAndOtherBroadcasts() {
        append(OTHER_BROADCAST, FRESH);
        append(BROADCAST - 1, FRESH);
        markDeleted(append(BROADCAST, FRESH));
        append(BROADCAST, CUTOFF); // 정확히 기준 시각이면 만료
        long boundary = append(BROADCAST, CUTOFF.plus(1, ChronoUnit.MICROS));
        append(BROADCAST, FRESH);

        assertThat(firstFrom(CUTOFF.minus(1, ChronoUnit.DAYS))).isEqualTo(boundary);
    }

    /** 시각이 역전돼도 가장 이른 시각이 아니라 조건에 맞는 가장 작은 ID다. created_at 순서로 찾으면 세 번째 메시지가 나와 첫 메시지가 빠진다. */
    @Test
    void firstVisibleIdFromIsTheSmallestIdEvenWhenClockWentBack() {
        long ahead = append(BROADCAST, FRESH.plusSeconds(20));
        append(BROADCAST, FRESH.minusSeconds(5));
        append(BROADCAST, FRESH.plusSeconds(1));

        assertThat(firstFrom(FRESH)).isEqualTo(ahead);
    }

    /** ID가 1부터이고 다른 방송과 번갈아 저장돼 연속하지 않을 때, 시작 ID − 1을 after로 넘기면 시작 메시지부터 모두 이어진다. */
    @Test
    void afterOneLessThanTheFirstIdStartsAtThatMessage() {
        jdbc.execute("TRUNCATE chat_messages RESTART IDENTITY");
        long first = append(BROADCAST, FRESH);
        append(OTHER_BROADCAST, FRESH);
        append(OTHER_BROADCAST, FRESH);
        long fourth = append(BROADCAST, FRESH.plusSeconds(1));
        append(OTHER_BROADCAST, FRESH);
        long sixth = append(BROADCAST, FRESH.plusSeconds(2));
        assertThat(List.of(first, fourth, sixth)).containsExactly(1L, 4L, 6L);

        assertThat(historyAfter(firstFrom(FRESH) - 1, 10)).containsExactly(1L, 4L, 6L);
        assertThat(historyAfter(firstFrom(FRESH.plusSeconds(1)) - 1, 10)).containsExactly(4L, 6L);
    }

    // ---- 조건의 정의와 같은 결과(CH-D069)

    /**
     * 최신·before·after를 모든 커서 경계와 페이지 크기에서, 저장된 행을 조건 그대로 거른 결과와 비교한다. 삭제·만료·다른 방송 행이 섞여 있고
     * 결과가 비는 경계(가장 오래된 메시지의 before, 마지막 메시지의 after)도 들어 있다.
     */
    @Test
    void everyCursorAndSizeMatchesTheDefinition() {
        List<Long> visible = new ArrayList<>();
        List<Long> all = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            append(i % 2 == 0 ? OTHER_BROADCAST : BROADCAST - 1, FRESH); // 방송 ID가 바로 앞뒤인 방송
            long id = append(BROADCAST, i % 5 == 3 ? CUTOFF : FRESH);
            all.add(id);
            if (i % 4 == 1) {
                markDeleted(id);
            } else if (i % 5 != 3) {
                visible.add(id);
            }
        }
        List<Long> newestFirst = visible.stream().sorted(Comparator.reverseOrder()).toList();

        for (int size : new int[] {1, 3, visible.size(), 101}) {
            assertThat(history(null, size)).isEqualTo(newestFirst.stream().limit(size).toList());
            for (long cursor : all) {
                assertThat(history(cursor, size)).as("before %s, %s건", cursor, size)
                        .isEqualTo(newestFirst.stream().filter(id -> id < cursor).limit(size).toList());
                assertThat(historyAfter(cursor, size)).as("after %s, %s건", cursor, size)
                        .isEqualTo(visible.stream().filter(id -> id > cursor).limit(size).toList());
            }
        }
    }

    /** 복구 커서가 다른 방송의 메시지 ID이거나 그 앞뒤에 다른 방송의 메시지가 섞여 있어도 요청한 방송의 메시지만 나온다. */
    @Test
    void afterNeverReturnsMessagesOfOtherBroadcasts() {
        long[] broadcasts = {BROADCAST - 1, BROADCAST, OTHER_BROADCAST};
        List<Long> cursors = new ArrayList<>(List.of(0L));
        List<List<Long>> stored = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (int i = 0; i < 30; i++) {
            int index = (i * i + i / 3) % broadcasts.length;
            long id = append(broadcasts[index], FRESH);
            stored.get(index).add(id);
            cursors.add(id);
        }
        assertThat(stored).allSatisfy(ids -> assertThat(ids).hasSizeGreaterThan(3));

        for (int index = 0; index < broadcasts.length; index++) {
            for (long cursor : cursors) {
                List<ChatMessage> found = repository.findHistoryAfter(broadcasts[index], cursor, CUTOFF, 101);
                assertThat(found).extracting(ChatMessage::getBroadcastId).containsOnly(found.isEmpty()
                        ? new Long[0] : new Long[] {broadcasts[index]});
                assertThat(found).extracting(ChatMessage::getId).as("방송 %s, after %s", broadcasts[index], cursor)
                        .isEqualTo(stored.get(index).stream().filter(id -> id > cursor).toList());
            }
        }
    }

    @Test
    void returnsNothingWhenEveryMessageIsExcluded() {
        append(OTHER_BROADCAST, FRESH);
        long deleted = append(BROADCAST, FRESH);
        markDeleted(deleted);
        long expired = append(BROADCAST, CUTOFF);

        assertThat(history(null, 30)).isEmpty();
        assertThat(history(expired + 1, 30)).isEmpty();
        assertThat(historyAfter(0, 30)).isEmpty();
    }
}
