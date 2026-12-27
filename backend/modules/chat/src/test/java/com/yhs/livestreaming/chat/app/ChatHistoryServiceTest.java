package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.LiveBroadcast;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.chat.domain.MessageType;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * 기록 조회 유스케이스(CH-D011~CH-D014). 방송 상태별 응답(CH-T005), 파라미터 검증과 순서, size+1·hasNext·nextCursor 경계(CH-T002),
 * 만료 기준 시각 1회 계산·마이크로초 절삭(CH-D013), 닉네임 일괄 조회(CH-T047). 저장소 쿼리 자체는 PostgreSQL 테스트
 * ({@code ChatMessageHistoryQueryTest})가 검증한다.
 */
class ChatHistoryServiceTest {

    private static final long BROADCAST = 10L;
    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00.123456789Z");
    private static final Instant CREATED = Instant.parse("2026-12-13T00:00:00Z");

    private final FakeMessages messages = new FakeMessages();
    private final FakeBroadcasts broadcasts = new FakeBroadcasts();
    private final FakeMembers members = new FakeMembers();
    private final CountingClock clock = new CountingClock(NOW);

    private final List<String> transactions = new ArrayList<>();

    private ChatHistoryService service(Duration retention) {
        return new ChatHistoryService(messages, broadcasts, members, new ChatRetentionProperties(retention),
                new ChatHistoryProperties(null), new RecordingTransactionManager(transactions), clock);
    }

    /** 시각 기준 조회를 동시에 {@code limit}건만 받는 서비스. */
    private ChatHistoryService limited(int limit, PlatformTransactionManager transactionManager) {
        return new ChatHistoryService(messages, broadcasts, members, new ChatRetentionProperties(null),
                new ChatHistoryProperties(limit), transactionManager, clock);
    }

    private ChatHistoryService service() {
        return service(null);
    }

    private static ChatMessage message(long id, long senderId) {
        ChatMessage message = ChatMessage.text(BROADCAST, senderId, UUID.randomUUID(), MessageContent.of("본문" + id), CREATED);
        try {
            Field field = ChatMessage.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(message, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return message;
    }

    /** 내림차순 ID {@code from}, from-1, ... 로 count건. 작성자는 모두 다르다(senderId = 1000 + id). */
    private void stubRows(long from, int count) {
        for (int i = 0; i < count; i++) {
            long id = from - i;
            messages.rows.add(message(id, 1000 + id));
            members.add(1000 + id, "닉" + id);
        }
    }

    private static void assertBusiness(Runnable call, String code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode().code()).isEqualTo(code));
    }

    // ---- 방송 상태(CH-D011, CH-T005)

    @Test
    void readyReturnsEmptyPageWithoutReadingMessages() {
        broadcasts.state = BroadcastState.READY;
        stubRows(5, 3);

        ChatHistoryPage page = service().findHistory(BROADCAST, null, null);

        assertThat(page.items()).isEmpty();
        assertThat(page.hasNext()).isFalse();
        assertThat(page.nextCursor()).isNull();
        assertThat(messages.calls).isZero();
        assertThat(members.calls).isZero();
    }

    @Test
    void missingOrDeletedBroadcastIsNotFound() {
        broadcasts.state = null;

        assertBusiness(() -> service().findHistory(BROADCAST, null, null), "BROADCAST_NOT_FOUND");
        assertThat(messages.calls).isZero();
        assertThat(ChatErrorCode.BROADCAST_NOT_FOUND.status().value()).isEqualTo(404);
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"LIVE", "INTERRUPTED", "ENDED"})
    void readableStatesReturnHistory(BroadcastState state) {
        broadcasts.state = state;
        stubRows(5, 2);

        ChatHistoryPage page = service().findHistory(BROADCAST, null, null);

        assertThat(page.items()).extracting(ChatHistoryItem::messageId).containsExactly(5L, 4L);
    }

    // ---- 이후 방향 조회(CH-D040, CH-T025·CH-T035)

    /** 오름차순 ID {@code from}, from+1, ... 로 count건. */
    private void stubAscendingRows(long from, int count) {
        for (long id = from; id < from + count; id++) {
            messages.rows.add(message(id, 1000 + id));
            members.add(1000 + id, "닉" + id);
        }
    }

    @Test
    void afterReturnsAscendingPageWithLastReturnedIdAsCursor() {
        stubAscendingRows(6, 4);

        ChatHistoryPage page = service().findHistoryAfter(BROADCAST, 5, 3);

        assertThat(page.items()).extracting(ChatHistoryItem::messageId).containsExactly(6L, 7L, 8L);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(8L);
        assertThat(messages.lastAfter).isEqualTo(5L);
        assertThat(messages.lastLimit).isEqualTo(4);
        assertThat(messages.lastCutoff).isEqualTo(Instant.parse("2026-11-14T00:00:00.123456Z"));
        assertThat(members.lastIds).containsExactly(1006L, 1007L, 1008L);
    }

    @Test
    void afterWithExactlySizeRowsHasNoNextPageAndDefaultSizeIsThirty() {
        stubAscendingRows(1, 30);

        ChatHistoryPage page = service().findHistoryAfter(BROADCAST, 0, null);

        assertThat(page.items()).hasSize(30);
        assertThat(page.hasNext()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @ParameterizedTest
    @CsvSource(value = {"-1,", "0,0", "0,101"})
    void invalidAfterOrSizeIsRejectedBeforeBroadcastLookup(long after, Integer size) {
        assertBusiness(() -> service().findHistoryAfter(BROADCAST, after, size), CommonErrorCode.INVALID_INPUT.code());
        assertThat(broadcasts.calls).isZero();
        assertThat(messages.calls).isZero();
    }

    @Test
    void afterFollowsBroadcastStateRules() {
        stubAscendingRows(1, 1);
        broadcasts.state = BroadcastState.READY;
        assertThat(service().findHistoryAfter(BROADCAST, 0, null).items()).isEmpty();
        assertThat(messages.calls).isZero();

        broadcasts.state = null;
        assertBusiness(() -> service().findHistoryAfter(BROADCAST, 0, null), "BROADCAST_NOT_FOUND");
    }

    // ---- 시각 기준 조회(CH-D080~CH-D082, CH-T059·CH-T061)

    private static final Instant FROM = Instant.parse("2026-12-13T00:00:00Z");

    @Test
    void fromReadsAscendingPageStartingAtTheFirstVisibleId() {
        messages.firstVisibleId = 6L;
        stubAscendingRows(6, 4);

        ChatHistoryPage page = service().findHistoryFrom(BROADCAST, FROM, 3);

        assertThat(page.items()).extracting(ChatHistoryItem::messageId).containsExactly(6L, 7L, 8L);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(8L);
        assertThat(messages.lastAfter).isEqualTo(5L);
        assertThat(messages.lastLimit).isEqualTo(4);
    }

    /** REST의 after 규칙(0 이상)과 관계없이, 시작 ID가 1이면 내부 after는 0이다. */
    @Test
    void fromStartingAtIdOneReadsAfterZero() {
        messages.firstVisibleId = 1L;
        stubAscendingRows(1, 1);

        assertThat(service().findHistoryFrom(BROADCAST, FROM, null).items())
                .extracting(ChatHistoryItem::messageId).containsExactly(1L);
        assertThat(messages.lastAfter).isZero();
    }

    @Test
    void fromWithoutAMatchingMessageIsAnEmptyPageWithoutSecondQuery() {
        stubAscendingRows(1, 1);

        ChatHistoryPage page = service().findHistoryFrom(BROADCAST, FROM, null);

        assertThat(page).isEqualTo(ChatHistoryPage.empty());
        assertThat(messages.lastFrom).isEqualTo(FROM);
        assertThat(messages.calls).isZero();
        assertThat(members.calls).isZero();
    }

    /** 두 SQL이 요청에서 한 번 계산한 만료 기준을 같이 쓴다. 조회하는 동안 시계가 흘러도 판정이 바뀌지 않는다(CH-D082 (2)). */
    @Test
    void fromUsesOneExpiryCutoffForBothQueries() {
        messages.firstVisibleId = 6L;
        messages.afterFirstVisibleId = () -> clock.now = NOW.plus(Duration.ofDays(1));
        stubAscendingRows(6, 1);

        service().findHistoryFrom(BROADCAST, FROM, null);

        Instant cutoff = Instant.parse("2026-11-14T00:00:00.123456Z");
        assertThat(messages.firstCutoff).isEqualTo(cutoff);
        assertThat(messages.lastCutoff).isEqualTo(cutoff);
        assertThat(clock.calls).isEqualTo(1);
    }

    /** 만료 기준은 요청 시작 때 정한다. 방송을 조회하는 동안 만료 경계를 지나도 두 SQL은 처음 기준을 쓴다(CH-D082 (2)). */
    @Test
    void fromKeepsTheCutoffFromTheRequestStartWhenTimePassesDuringTheBroadcastLookup() {
        messages.firstVisibleId = 6L;
        broadcasts.duringFindStatus = () -> clock.now = NOW.plus(Duration.ofDays(1));
        stubAscendingRows(6, 1);

        service().findHistoryFrom(BROADCAST, FROM, null);

        Instant cutoff = Instant.parse("2026-11-14T00:00:00.123456Z");
        assertThat(messages.firstCutoff).isEqualTo(cutoff);
        assertThat(messages.lastCutoff).isEqualTo(cutoff);
        assertThat(clock.calls).isEqualTo(1);
    }

    @Test
    void fromIsTruncatedToMicroseconds() {
        service().findHistoryFrom(BROADCAST, Instant.parse("2026-12-13T00:00:00.123456999Z"), null);

        assertThat(messages.lastFrom).isEqualTo(Instant.parse("2026-12-13T00:00:00.123456Z"));
    }

    @ParameterizedTest
    @CsvSource({"0", "101"})
    void invalidSizeWithFromIsRejectedBeforeBroadcastLookup(int size) {
        assertBusiness(() -> service().findHistoryFrom(BROADCAST, FROM, size), CommonErrorCode.INVALID_INPUT.code());
        assertThat(broadcasts.calls).isZero();
        assertThat(messages.lastFrom).isNull();
    }

    @Test
    void fromFollowsBroadcastStateRules() {
        messages.firstVisibleId = 1L;
        stubAscendingRows(1, 1);
        broadcasts.state = BroadcastState.READY;
        assertThat(service().findHistoryFrom(BROADCAST, FROM, null).items()).isEmpty();
        assertThat(messages.lastFrom).isNull();

        broadcasts.state = null;
        assertBusiness(() -> service().findHistoryFrom(BROADCAST, FROM, null), "BROADCAST_NOT_FOUND");
    }

    // ---- 시각 기준 조회의 동시 실행 제한(CH-D083, CH-T062). 조회나 트랜잭션 처리 도중에 다시 불러 허가를 쥔 상태를 만든다

    /** 허가 획득 → 트랜잭션 시작 → 종료 → 허가 반환. 시작 직전과 종료 직후에도 허가를 쥐고 있어야 다른 요청이 거부된다. */
    @Test
    void fromHoldsThePermitFromBeforeTheTransactionUntilItHasEnded() {
        List<String> events = new ArrayList<>();
        AtomicReference<ChatHistoryService> target = new AtomicReference<>();
        AtomicBoolean readOnly = new AtomicBoolean();
        target.set(limited(1, new RecordingTransactionManager(events) {
            private boolean probing;

            private void probe() {
                if (probing) {
                    return;
                }
                probing = true;
                try {
                    target.get().findHistoryFrom(BROADCAST, FROM, null);
                    events.add("entered");
                } catch (BusinessException rejected) {
                    events.add(rejected.errorCode().code());
                } finally {
                    probing = false;
                }
            }

            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                probe();
                readOnly.set(definition.isReadOnly());
                return super.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                super.commit(status);
                probe();
            }
        }));

        target.get().findHistoryFrom(BROADCAST, FROM, null);

        assertThat(events).containsExactly("CHAT_HISTORY_BUSY", "begin", "commit", "CHAT_HISTORY_BUSY");
        assertThat(readOnly).isTrue();
    }

    /** 거부된 요청은 트랜잭션도 방송 조회도 시작하지 않는다. 거부가 남의 허가를 돌려주면 두 번째 시도가 통과한다. */
    @Test
    void rejectedFromUsesNoTransactionAndReturnsNoPermit() {
        ChatHistoryService service = limited(1, new RecordingTransactionManager(transactions));
        messages.afterFirstVisibleId = () -> {
            assertBusiness(() -> service.findHistoryFrom(BROADCAST, FROM, null), "CHAT_HISTORY_BUSY");
            assertBusiness(() -> service.findHistoryFrom(BROADCAST, FROM, null), "CHAT_HISTORY_BUSY");
        };

        service.findHistoryFrom(BROADCAST, FROM, null);

        assertThat(transactions).containsExactly("begin", "commit");
        assertThat(broadcasts.calls).isEqualTo(1);
        assertThat(ChatErrorCode.HISTORY_BUSY.status().value()).isEqualTo(503);
    }

    /** DB 없이 판정할 수 있는 잘못된 입력은 허용량이 없어도 400이다. */
    @ParameterizedTest
    @CsvSource({"0", "101"})
    void invalidSizeIsRejectedAsInputEvenWithoutAPermit(int size) {
        ChatHistoryService service = limited(1, new RecordingTransactionManager(transactions));
        AtomicInteger checked = new AtomicInteger();
        messages.afterFirstVisibleId = () -> {
            assertBusiness(() -> service.findHistoryFrom(BROADCAST, FROM, size), CommonErrorCode.INVALID_INPUT.code());
            checked.incrementAndGet();
        };

        service.findHistoryFrom(BROADCAST, FROM, null);

        assertThat(checked).hasValue(1);
    }

    @Test
    void latestBeforeAndAfterAreNotLimited() {
        ChatHistoryService service = limited(1, new RecordingTransactionManager(transactions));
        stubRows(5, 1);
        List<Integer> sizes = new ArrayList<>();
        messages.afterFirstVisibleId = () -> {
            sizes.add(service.findHistory(BROADCAST, null, null).items().size());
            sizes.add(service.findHistory(BROADCAST, 9L, null).items().size());
            sizes.add(service.findHistoryAfter(BROADCAST, 1L, null).items().size());
        };

        service.findHistoryFrom(BROADCAST, FROM, null);

        assertThat(sizes).containsExactly(1, 1, 1);
    }

    @Test
    void thePermitIsReturnedAfterNotFoundAndFailures() {
        AtomicBoolean noConnection = new AtomicBoolean();
        ChatHistoryService service = limited(1, new RecordingTransactionManager(transactions) {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                if (noConnection.get()) {
                    throw new CannotCreateTransactionException("연결 없음");
                }
                return super.getTransaction(definition);
            }
        });

        broadcasts.state = null;
        assertBusiness(() -> service.findHistoryFrom(BROADCAST, FROM, null), "BROADCAST_NOT_FOUND");
        broadcasts.state = BroadcastState.LIVE;
        messages.afterFirstVisibleId = () -> {
            throw new IllegalStateException("조회 실패");
        };
        assertThatThrownBy(() -> service.findHistoryFrom(BROADCAST, FROM, null)).hasMessage("조회 실패");
        messages.afterFirstVisibleId = () -> { };
        noConnection.set(true);
        assertThatThrownBy(() -> service.findHistoryFrom(BROADCAST, FROM, null))
                .isInstanceOf(CannotCreateTransactionException.class);
        noConnection.set(false);

        assertThat(service.findHistoryFrom(BROADCAST, FROM, null)).isEqualTo(ChatHistoryPage.empty());
        assertThat(transactions).containsExactly("begin", "rollback", "begin", "rollback", "begin", "commit");
    }

    // ---- 파라미터(CH-D012 (1)(2), ④ 설계 세부 Q2: 검증이 먼저다)

    @ParameterizedTest
    @CsvSource(value = {"0,", "101,", "-1,", ",0", ",-5", "30,0"})
    void invalidSizeOrBeforeIsRejectedBeforeBroadcastLookup(Integer size, Long before) {
        assertBusiness(() -> service().findHistory(BROADCAST, before, size), CommonErrorCode.INVALID_INPUT.code());
        assertThat(broadcasts.calls).isZero();
        assertThat(messages.calls).isZero();
    }

    @Test
    void invalidInputIsRejectedEvenForReadyBroadcast() {
        broadcasts.state = BroadcastState.READY;

        assertBusiness(() -> service().findHistory(BROADCAST, null, 0), CommonErrorCode.INVALID_INPUT.code());
        assertThat(broadcasts.calls).isZero();
    }

    @Test
    void defaultSizeIsThirtyAndReadsOneMore() {
        service().findHistory(BROADCAST, null, null);

        assertThat(messages.lastLimit).isEqualTo(31);
        assertThat(messages.lastBefore).isNull();
    }

    @Test
    void beforeAndSizeArePassedToQuery() {
        service().findHistory(BROADCAST, 77L, 100);

        assertThat(messages.lastBefore).isEqualTo(77L);
        assertThat(messages.lastLimit).isEqualTo(101);
        assertThat(messages.lastBroadcastId).isEqualTo(BROADCAST);
    }

    // ---- size+1 경계(CH-D012 (3)(4), CH-T002)

    @Test
    void moreThanSizeMeansNextPageWithLastReturnedIdAsCursor() {
        stubRows(10, 4);

        ChatHistoryPage page = service().findHistory(BROADCAST, null, 3);

        assertThat(page.items()).extracting(ChatHistoryItem::messageId).containsExactly(10L, 9L, 8L);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(8L);
    }

    @Test
    void exactlySizeMeansNoNextPage() {
        stubRows(10, 3);

        ChatHistoryPage page = service().findHistory(BROADCAST, null, 3);

        assertThat(page.items()).hasSize(3);
        assertThat(page.hasNext()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void emptyPageHasNoCursorAndSkipsMemberLookup() {
        ChatHistoryPage page = service().findHistory(BROADCAST, 5L, null);

        assertThat(page.items()).isEmpty();
        assertThat(page.hasNext()).isFalse();
        assertThat(page.nextCursor()).isNull();
        assertThat(members.calls).isZero();
    }

    @Test
    void itemCarriesMessageFields() {
        stubRows(7, 1);

        ChatHistoryItem item = service().findHistory(BROADCAST, null, null).items().get(0);

        assertThat(item).isEqualTo(new ChatHistoryItem(7L, BROADCAST, 1007L, "닉7", MessageType.TEXT, "본문7", null, CREATED));
    }

    // ---- 만료 기준 시각(CH-D013 (2), ④ 설계 세부)

    @Test
    void cutoffIsComputedOnceFromClockMinusRetention() {
        service().findHistory(BROADCAST, null, null);

        assertThat(messages.lastCutoff).isEqualTo(Instant.parse("2026-11-14T00:00:00.123456Z"));
        assertThat(clock.calls).isEqualTo(1);
    }

    @Test
    void cutoffIsTruncatedAfterSubtractingRetention() {
        clock.now = Instant.parse("2026-12-14T00:00:00.000000999Z");

        service(Duration.ofNanos(500)).findHistory(BROADCAST, null, null);

        // 뺀 뒤 자르면 .000000499 → .000000. 먼저 자르고 빼면 하루 전 59.9999995가 되어 다르다
        assertThat(messages.lastCutoff).isEqualTo(Instant.parse("2026-12-14T00:00:00Z"));
    }

    @Test
    void readyDoesNotReadClock() {
        broadcasts.state = BroadcastState.READY;

        service().findHistory(BROADCAST, null, null);

        assertThat(clock.calls).isZero();
    }

    // ---- 닉네임(CH-D014, CH-T047)

    @Test
    void nicknamesAreLookedUpOnceForDistinctReturnedSenders() {
        messages.rows.add(message(9, 1));
        messages.rows.add(message(8, 2));
        messages.rows.add(message(7, 1));
        members.add(1, "가");
        members.add(2, "나");

        ChatHistoryPage page = service().findHistory(BROADCAST, null, null);

        assertThat(members.calls).isEqualTo(1);
        assertThat(members.lastIds).containsExactlyInAnyOrder(1L, 2L).hasSize(2);
        assertThat(page.items()).extracting(ChatHistoryItem::senderNickname).containsExactly("가", "나", "가");
    }

    @Test
    void maxSizeLooksUpAtMostBatchLimitExcludingExtraRow() {
        stubRows(1000, 101);

        ChatHistoryPage page = service().findHistory(BROADCAST, null, 100);

        assertThat(page.items()).hasSize(100);
        assertThat(members.lastIds).hasSize(MemberQueryApi.MAX_BATCH_SIZE).doesNotContain(1000L + 900L);
    }

    @Test
    void missingSenderFailsWithBroadcastAndSenderInMessage() {
        messages.rows.add(message(9, 55));

        assertThatThrownBy(() -> service().findHistory(BROADCAST, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("broadcastId=" + BROADCAST)
                .hasMessageContaining("senderId=55");
    }

    // ---- Fake

    private static final class FakeMessages implements ChatMessageRepository {
        final List<ChatMessage> rows = new ArrayList<>();
        int calls;
        long lastBroadcastId;
        Long lastBefore;
        Long lastAfter;
        Instant lastCutoff;
        int lastLimit;
        Long firstVisibleId;
        Instant lastFrom;
        Instant firstCutoff;
        Runnable afterFirstVisibleId = () -> { };

        @Override
        public List<ChatMessage> findHistory(long broadcastId, Long beforeMessageId, Instant expiryCutoff, int limit) {
            calls++;
            lastBroadcastId = broadcastId;
            lastBefore = beforeMessageId;
            lastCutoff = expiryCutoff;
            lastLimit = limit;
            return List.copyOf(rows.subList(0, Math.min(limit, rows.size())));
        }

        @Override
        public List<ChatMessage> findHistoryAfter(long broadcastId, long afterMessageId, Instant expiryCutoff, int limit) {
            lastAfter = afterMessageId;
            return findHistory(broadcastId, null, expiryCutoff, limit);
        }

        @Override
        public Optional<Long> findFirstVisibleIdFrom(long broadcastId, Instant from, Instant expiryCutoff) {
            lastFrom = from;
            firstCutoff = expiryCutoff;
            afterFirstVisibleId.run();
            return Optional.ofNullable(firstVisibleId);
        }

        @Override
        public int deleteExpired(Instant expiryCutoff, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ChatMessage append(ChatMessage message) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void lockBroadcast(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<ChatMessage> findBySenderAndClientMessageId(long senderId, UUID clientMessageId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<ChatMessage> findByDonationId(long donationId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<ChatMessage> findById(long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean markDeleted(long broadcastId, long messageId, Instant deletedAt) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeBroadcasts implements BroadcastQueryApi {
        BroadcastState state = BroadcastState.LIVE;
        int calls;
        Runnable duringFindStatus = () -> { };

        @Override
        public Optional<BroadcastStatusView> findStatus(long broadcastId) {
            calls++;
            duringFindStatus.run();
            return state == null ? Optional.empty()
                    : Optional.of(new BroadcastStatusView(broadcastId, 1L, state, null, "0".repeat(32)));
        }

        @Override
        public Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PublishAllowance checkPublishAllowance(long broadcastId, long memberId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<LiveBroadcast> findLiveBroadcasts(long afterBroadcastId, int limit) {
            throw new UnsupportedOperationException();
        }
    }

    /** 실제 계약처럼 100개를 넘기면 예외이고, 없는 ID는 결과에서 빠진다. */
    private static final class FakeMembers implements MemberQueryApi {
        final Map<Long, String> nicknames = new HashMap<>();
        int calls;
        List<Long> lastIds = List.of();

        void add(long memberId, String nickname) {
            nicknames.put(memberId, nickname);
        }

        @Override
        public List<MemberSummary> findAllByIds(Collection<Long> memberIds) {
            calls++;
            if (memberIds.size() > MAX_BATCH_SIZE) {
                throw new IllegalArgumentException("too many ids: " + memberIds.size());
            }
            lastIds = List.copyOf(memberIds);
            return new LinkedHashSet<>(memberIds).stream().filter(nicknames::containsKey)
                    .map(id -> new MemberSummary(id, nicknames.get(id), "USER", MemberAccountStatus.ACTIVE)).toList();
        }

        @Override
        public Optional<MemberSummary> findById(long memberId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isActive(long memberId) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class CountingClock extends Clock {
        Instant now;
        int calls;

        CountingClock(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            calls++;
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
