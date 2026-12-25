package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageType;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 후원 확정 이벤트 소비(CH-D073~CH-D075, CH-T030·CH-T031·CH-T056). 저장소·방송·회원·발행은 대역이고, 트랜잭션 시작·커밋·롤백과 시각
 * 읽기를 같은 순서 목록에 남긴다. 실제 커밋 경계·동시성은 {@link ChatDonationPersistenceTest}가 맡는다.
 */
class ChatDonationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T10:00:00.123456Z");
    private static final Duration PERIOD = Duration.ofDays(30);
    private static final long BROADCAST = 7L;
    private static final long DONOR = 42L;
    private static final long DONATION = 500L;
    private static final UUID EVENT = UUID.fromString("f0c1bdb4-5e22-45b1-a82d-05a11e976e63");

    private final List<String> events = new ArrayList<>();
    private final ChatMessageRepository repository = mock(ChatMessageRepository.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final List<ChatHistoryItem> published = new ArrayList<>();
    private RuntimeException publishFailure;
    private final Clock clock = new Clock() {
        @Override
        public Instant instant() {
            events.add("clock");
            return NOW;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    };
    private final ChatDonationService service = new ChatDonationService(repository, broadcasts, members, item -> {
        events.add("publish");
        if (publishFailure != null) {
            throw publishFailure;
        }
        published.add(item);
    }, new ChatRetentionProperties(PERIOD), new RecordingTransactionManager(events), clock);

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void recordCalls() {
        willAnswer(call -> events.add("lock")).given(repository).lockBroadcast(anyLong());
        given(repository.findByDonationId(anyLong())).willAnswer(call -> {
            events.add("find");
            return Optional.empty();
        });
        givenBroadcast(Optional.of(BroadcastState.LIVE));
        given(repository.append(any())).willAnswer(call -> {
            events.add("append");
            ChatMessage message = call.getArgument(0);
            ReflectionTestUtils.setField(message, "id", 1001L);
            return message;
        });
        given(members.findById(DONOR)).willReturn(Optional.of(
                new MemberSummary(DONOR, "후원자01", "USER", MemberAccountStatus.ACTIVE)));
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(ChatDonationService.class)).addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        ((Logger) LoggerFactory.getLogger(ChatDonationService.class)).detachAppender(logs);
    }

    private void givenBroadcast(Optional<BroadcastState> state) {
        willAnswer(call -> {
            events.add("status");
            return state.map(s -> new BroadcastStatusView(BROADCAST, 1L, s, null, "a".repeat(32)));
        }).given(broadcasts).findStatus(BROADCAST);
    }

    private static DonationCompletedEvent event(long donationId, long amount, String message, Instant occurredAt) {
        return new DonationCompletedEvent(EVENT, donationId, UUID.randomUUID(), BROADCAST, DONOR, 1L, amount, message,
                occurredAt);
    }

    private static DonationCompletedEvent event(String message) {
        return event(DONATION, 5_000, message, NOW.minusSeconds(3));
    }

    // ---- 저장·전파 (CH-T030) ----

    @Test
    void savesInOrderAndPublishesAfterCommit() {
        assertThat(service.consume(event("응원합니다"))).isEqualTo(DonationDeliveryResult.CREATED);

        assertThat(events).containsExactly("begin", "lock", "find", "clock", "status", "append", "commit", "publish");
        assertThat(published).containsExactly(new ChatHistoryItem(1001L, BROADCAST, null, "후원자01",
                MessageType.DONATION, "응원합니다", 5_000L, NOW));
    }

    @Test
    void donationWithoutMessageIsPublishedWithNullContent() {
        assertThat(service.consume(event(null))).isEqualTo(DonationDeliveryResult.CREATED);

        assertThat(published).singleElement().satisfies(item -> {
            assertThat(item.content()).isNull();
            assertThat(item.donationAmount()).isEqualTo(5_000L);
        });
    }

    @ParameterizedTest
    @EnumSource(BroadcastState.class)
    void everyExistingBroadcastStateIsStoredAndPublished(BroadcastState state) {
        givenBroadcast(Optional.of(state));

        assertThat(service.consume(event("응원"))).isEqualTo(DonationDeliveryResult.CREATED);
        assertThat(published).hasSize(1);
    }

    @Test
    void missingOrDeletedBroadcastIsRejectedWithReason() {
        givenBroadcast(Optional.empty());

        assertThat(service.consume(event("비밀본문"))).isEqualTo(DonationDeliveryResult.REJECTED);
        assertThat(events).doesNotContain("append", "publish");
        assertLogged(Level.WARN, "BROADCAST_NOT_FOUND");
    }

    // ---- 전파 실패와 저장 실패의 구분 (CH-D074 (4)) ----

    @Test
    void publishFailureAfterCommitIsStillCreated() {
        publishFailure = new IllegalStateException("broker failed for 비밀본문");

        assertThat(service.consume(event("비밀본문"))).isEqualTo(DonationDeliveryResult.CREATED);
        assertThat(events).containsSubsequence("commit", "publish").doesNotContain("rollback");
        assertThat(logs.list).singleElement().satisfies(log -> {
            assertThat(log.getLevel()).isEqualTo(Level.WARN);
            assertThat(log.getFormattedMessage()).contains("propagation failed", "messageId=1001")
                    .doesNotContain("비밀본문");
            assertThat(log.getThrowableProxy()).isNull();
        });
    }

    @Test
    void storageFailureIsLoggedSafelyAndTheSameExceptionIsRethrown() { // CH-D075 (2)·(4)
        RuntimeException failure = new IllegalStateException("Failing row contains (비밀본문)",
                new IllegalArgumentException("원인의 비밀본문"));
        willThrow(failure).given(repository).append(any());

        assertThatThrownBy(() -> service.consume(event("비밀본문"))).isSameAs(failure);
        assertThat(events).endsWith("rollback").doesNotContain("publish");
        assertStorageFailureLogged("java.lang.IllegalStateException");
    }

    @Test
    void commitFailureIsLoggedAndRethrownWithoutPublishing() {
        RuntimeException failure = new IllegalStateException("commit failed for 비밀본문");
        ChatDonationService failing = new ChatDonationService(repository, broadcasts, members, item -> events.add("publish"),
                new ChatRetentionProperties(PERIOD), new RecordingTransactionManager(events) {
                    @Override
                    public void commit(TransactionStatus status) {
                        throw failure;
                    }
                }, clock);

        assertThatThrownBy(() -> failing.consume(event("비밀본문"))).isSameAs(failure);
        assertThat(events).contains("append").doesNotContain("publish");
        assertStorageFailureLogged("java.lang.IllegalStateException");
    }

    @Test
    void lockTimeoutIsThrownOnceWithoutRetry() { // CH-D075 (2)·(3)
        willAnswer(call -> {
            events.add("lock");
            throw new ChatMessageLockTimeoutException();
        }).given(repository).lockBroadcast(BROADCAST);

        assertThatThrownBy(() -> service.consume(event("응원"))).isInstanceOf(ChatMessageLockTimeoutException.class);
        assertThat(events).containsExactly("begin", "lock", "rollback");
        assertStorageFailureLogged(ChatMessageLockTimeoutException.class.getName());
    }

    @Test
    void refusesToJoinCallerTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.consume(event("응원")))
                    .isInstanceOf(IllegalTransactionStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertThat(events).isEmpty();
    }

    // ---- 멱등·만료 (CH-T031) ----

    @Test
    void existingMessageIsNotStoredOrPublishedAgainEvenWhenDeletedOrExpired() {
        ChatMessage deleted = ChatMessage.donation(BROADCAST, DONOR, DONATION, 5_000, null, NOW.minus(PERIOD));
        ReflectionTestUtils.setField(deleted, "deletedAt", NOW);
        willAnswer(call -> {
            events.add("find");
            return Optional.of(deleted);
        }).given(repository).findByDonationId(DONATION);

        assertThat(service.consume(event(DONATION, 5_000, null, NOW.minus(PERIOD))))
                .isEqualTo(DonationDeliveryResult.ALREADY_EXISTS);
        assertThat(events).containsExactly("begin", "lock", "find", "commit");
    }

    @Test
    void donationCompletedAtOrBeforeTheExpiryCutoffIsRejected() {
        assertThat(service.consume(event(DONATION, 5_000, "비밀본문", NOW.minus(PERIOD))))
                .isEqualTo(DonationDeliveryResult.REJECTED);

        assertThat(events).doesNotContain("append", "publish");
        assertLogged(Level.WARN, "EXPIRED");
    }

    @Test
    void donationCompletedOneMicrosecondAfterTheCutoffIsStored() {
        assertThat(service.consume(event(DONATION, 5_000, null, NOW.minus(PERIOD).plusNanos(1_000))))
                .isEqualTo(DonationDeliveryResult.CREATED);
    }

    // ---- 계약 위반 (CH-T056 (2)·(3)) ----

    @ParameterizedTest
    @CsvSource({"0, 5000, DONATION_ID_NOT_POSITIVE", "500, 0, AMOUNT_NOT_POSITIVE", "500, -1, AMOUNT_NOT_POSITIVE"})
    void invalidNumbersAreThrownBeforeAnyStorageAccess(long donationId, long amount, String reason) {
        assertInvalid(event(donationId, amount, "비밀본문", NOW), reason);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void invalidDonorIsThrownBeforeAnyStorageAccess(long donorId) { // 저장하면 닉네임을 찾지 못해 기록 조회가 실패한다
        DonationCompletedEvent valid = event("비밀본문");
        assertInvalid(new DonationCompletedEvent(valid.eventId(), valid.donationId(), valid.orderId(),
                valid.broadcastId(), donorId, valid.recipientId(), valid.amount(), valid.message(), valid.occurredAt()),
                "DONOR_ID_NOT_POSITIVE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"비밀\n본문:CONTENT_CONTROL_CHARACTER", "  :CONTENT_BLANK"})
    void invalidContentIsThrownWithoutLeakingIt(String input) {
        int split = input.lastIndexOf(':');
        assertInvalid(event(input.substring(0, split)), input.substring(split + 1));
    }

    @Test
    void contentOver300CodePointsIsInvalid() {
        assertInvalid(event("가".repeat(301)), "CONTENT_TOO_LONG");
    }

    @Test
    void missingOccurredAtIsInvalid() {
        assertInvalid(event(DONATION, 5_000, null, null), "OCCURRED_AT_MISSING");
    }

    private void assertInvalid(DonationCompletedEvent event, String reason) {
        assertThatThrownBy(() -> service.consume(event)).isInstanceOf(InvalidDonationEventException.class)
                .hasMessageContaining(reason).hasNoCause()
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("비밀", "본문", "가가"));
        assertThat(events).isEmpty();
        assertLogged(Level.ERROR, reason);
    }

    private void assertStorageFailureLogged(String type) {
        assertThat(logs.list).singleElement().satisfies(log -> {
            assertThat(log.getLevel()).isEqualTo(Level.WARN);
            assertThat(log.getFormattedMessage()).endsWith("eventId=" + EVENT + ", donationId=500, broadcastId=7, type=" + type);
            assertThat(log.getThrowableProxy()).isNull();
        });
    }

    private void assertLogged(Level level, String reason) {
        assertThat(logs.list).singleElement().satisfies(log -> {
            assertThat(log.getLevel()).isEqualTo(level);
            assertThat(log.getFormattedMessage()).contains("eventId=" + EVENT, "donationId=", "broadcastId=7",
                    "reason=" + reason).doesNotContain("비밀", "본문", "가가");
            assertThat(log.getThrowableProxy()).isNull();
        });
    }
}
