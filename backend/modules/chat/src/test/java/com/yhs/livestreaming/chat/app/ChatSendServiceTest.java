package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willReturn;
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
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.chat.domain.MessageType;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 메시지 전송 유스케이스(CH-D020~CH-D027). 저장소·방송·회원·발행·전송 제한 포트는 대역이고, 트랜잭션 관리자는 시작·커밋·롤백을 기록해
 * 저장소 호출·전파와 같은 순서 목록에 남긴다. 그래서 "전송 제한 → 잠금 → 멱등 조회 → 상태 판정 → 저장 → 커밋 → 전파"와 "롤백 뒤에는
 * 전파 없음"을 순서로 확인한다.
 * 실제 PostgreSQL 잠금·제약은 out 통합 테스트, 실제 연결은 app 통합 테스트가 맡는다.
 */
class ChatSendServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00.123456789Z");
    private static final long BROADCAST = 7L;
    private static final long SENDER = 42L;
    private static final UUID KEY = UUID.fromString("f0c1bdb4-5e22-45b1-a82d-05a11e976e63");

    private final List<String> events = new ArrayList<>();
    private final ChatMessageRepository repository = mock(ChatMessageRepository.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final List<ChatHistoryItem> published = new ArrayList<>();
    private final ChatMessagePublisher publisher = item -> {
        events.add("publish");
        published.add(item);
    };
    private final PlatformTransactionManager transactions = new RecordingTransactionManager(events);
    private final RecordingRateLimiter limiter = new RecordingRateLimiter(events);
    private int pendingDeliveries;
    private final ChatSendOverloadPolicy overload = new ChatSendOverloadPolicy(() -> pendingDeliveries,
            new ChatOutboundProperties(5, 10, null), Clock.fixed(NOW, ZoneOffset.UTC));
    private final ChatSendService service = new ChatSendService(repository, broadcasts, members, publisher, limiter,
            overload, transactions, Clock.fixed(NOW, ZoneOffset.UTC));

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void recordCalls() {
        willAnswer(call -> events.add("lock")).given(repository).lockBroadcast(anyLong());
        given(repository.findBySenderAndClientMessageId(anyLong(), any())).willAnswer(call -> {
            events.add("find");
            return Optional.empty();
        });
        given(broadcasts.findStatus(anyLong())).willAnswer(call -> {
            events.add("status");
            return Optional.of(status(BroadcastState.LIVE));
        });
        given(repository.append(any())).willAnswer(call -> {
            events.add("append");
            ChatMessage message = call.getArgument(0);
            ReflectionTestUtils.setField(message, "id", 1001L);
            return message;
        });
        given(members.findById(SENDER)).willReturn(Optional.of(
                new MemberSummary(SENDER, "시청자01", "USER", MemberAccountStatus.ACTIVE)));

        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(ChatSendService.class)).addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        ((Logger) LoggerFactory.getLogger(ChatSendService.class)).detachAppender(logs);
    }

    private static BroadcastStatusView status(BroadcastState state) {
        return new BroadcastStatusView(BROADCAST, 1L, state, null, "a".repeat(32));
    }

    private static ChatSendCommand command(String content) {
        return new ChatSendCommand(BROADCAST, SENDER, KEY, content);
    }

    private static ChatMessage stored(long broadcastId, String content) {
        ChatMessage message = ChatMessage.text(broadcastId, SENDER, KEY, MessageContent.of(content),
                Instant.parse("2026-12-14T09:00:00Z"));
        ReflectionTestUtils.setField(message, "id", 900L);
        return message;
    }

    private void givenExisting(ChatMessage existing) {
        willAnswer(call -> {
            events.add("find");
            return Optional.of(existing);
        }).given(repository).findBySenderAndClientMessageId(SENDER, KEY);
    }

    private void assertRejected(ChatSendCommand command, String code) {
        assertThatThrownBy(() -> service.send(command))
                .isInstanceOfSatisfying(ChatSendRejectedException.class,
                        ex -> assertThat(ex.code().code()).isEqualTo(code));
    }

    // ---- 저장·전파 (CH-T013, CH-T014) ----

    @Test
    void savesInOrderThenPublishesAfterCommit() {
        ChatSendResult result = service.send(command("  안녕하세요!  "));

        assertThat(result).isEqualTo(ChatSendResult.SENT);
        assertThat(events).containsExactly("limit", "begin", "lock", "find", "status", "append", "commit", "publish");
        ChatHistoryItem item = published.get(0);
        assertThat(item).isEqualTo(new ChatHistoryItem(1001L, BROADCAST, SENDER, "시청자01", MessageType.TEXT, "안녕하세요!", null,
                Instant.parse("2026-12-14T10:00:00.123456Z")));
    }

    @Test
    void refusesToJoinCallerTransactionSoNothingIsPublishedBeforeRealCommit() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.send(command("hi"))).isInstanceOf(IllegalTransactionStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertThat(events).isEmpty();
    }

    @Test
    void unexpectedFailureInsideTransactionRollsBackWithoutPublishing() {
        willThrow(new IllegalStateException("db down")).given(repository).append(any());

        assertThatThrownBy(() -> service.send(command("hi"))).isInstanceOf(IllegalStateException.class);
        assertThat(events).containsExactly("limit", "begin", "lock", "find", "status", "rollback");
    }

    // ---- 커밋 뒤 전파 실패 (CH-T014, CH-D024) ----

    @Test
    void publishFailureAfterCommitIsNotReportedAndLogsOnlyTrackingIds() {
        ChatMessagePublisher failing = item -> {
            throw new IllegalStateException("broker failed for 비밀본문");
        };
        ChatSendService withFailingPublisher = new ChatSendService(repository, broadcasts, members, failing, limiter,
                overload, transactions, Clock.fixed(NOW, ZoneOffset.UTC));

        ChatSendResult result = withFailingPublisher.send(command("비밀본문"));

        assertThat(result).isEqualTo(ChatSendResult.SENT);
        assertThat(events).contains("commit").doesNotContain("rollback");
        assertPropagationFailureLoggedWithoutContent();
    }

    @Test
    void nicknameLookupFailureAfterCommitIsPropagationFailure() {
        given(members.findById(SENDER)).willReturn(Optional.empty());

        ChatSendResult result = service.send(command("비밀본문"));

        assertThat(result).isEqualTo(ChatSendResult.SENT);
        assertThat(published).isEmpty();
        assertPropagationFailureLoggedWithoutContent();
    }

    private void assertPropagationFailureLoggedWithoutContent() {
        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("broadcastId=7").contains("messageId=1001")
                .doesNotContain("비밀본문").doesNotContain(KEY.toString());
        assertThat(event.getThrowableProxy()).isNull(); // 예외 메시지에 본문이 섞일 수 있어 남기지 않는다
    }

    // ---- 입력 검증 (CH-T015) ----

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "줄\n바꿈", "\uD800"})
    void invalidContentIsRejectedBeforeAnyStorageAccess(String content) {
        assertRejected(command(content), "COMMON_INVALID_INPUT");
        assertThat(events).isEmpty();
    }

    @Test
    void contentOver300CodePointsIsRejected() {
        assertRejected(command("😀".repeat(301)), "COMMON_INVALID_INPUT");
        assertThat(events).isEmpty();
    }

    @Test
    void exactly300CodePointsIsSaved() {
        assertThat(service.send(command("😀".repeat(300)))).isEqualTo(ChatSendResult.SENT);
    }

    // ---- 방송 상태 (CH-T017, CH-D020) ----

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"READY", "INTERRUPTED", "ENDED"})
    void notLiveBroadcastIsRejectedAfterLockAndRolledBack(BroadcastState state) {
        willAnswer(call -> {
            events.add("status");
            return Optional.of(status(state));
        }).given(broadcasts).findStatus(BROADCAST);

        assertRejected(command("hi"), "CHAT_BROADCAST_NOT_LIVE");
        assertThat(events).containsExactly("limit", "begin", "lock", "find", "status", "rollback");
    }

    @Test
    void missingOrDeletedBroadcastIsNotFound() {
        willAnswer(call -> {
            events.add("status");
            return Optional.empty();
        }).given(broadcasts).findStatus(BROADCAST);

        assertRejected(command("hi"), "BROADCAST_NOT_FOUND");
        assertThat(events).containsExactly("limit", "begin", "lock", "find", "status", "rollback");
    }

    // ---- 멱등 (CH-T016, CH-D023) ----

    @Test
    void sameRetryIsSilentSuccessWithoutStatusCheckSaveOrPublish() {
        givenExisting(stored(BROADCAST, "hi"));
        willReturn(Optional.of(status(BroadcastState.ENDED))).given(broadcasts).findStatus(BROADCAST);

        ChatSendResult result = service.send(command("  hi "));

        assertThat(result).isEqualTo(ChatSendResult.DUPLICATE);
        assertThat(events).containsExactly("limit", "begin", "lock", "find", "commit");
        assertThat(published).isEmpty();
    }

    @Test
    void sameRetryOfLogicallyDeletedMessageIsSilentAndDoesNotExposeContent() {
        ChatMessage deleted = stored(BROADCAST, "hi");
        ReflectionTestUtils.setField(deleted, "deletedAt", Instant.parse("2026-12-14T09:30:00Z"));
        givenExisting(deleted);

        assertThat(service.send(command("hi"))).isEqualTo(ChatSendResult.DUPLICATE);
        assertThat(published).isEmpty();
    }

    @Test
    void sameKeyWithDifferentContentIsConflict() {
        givenExisting(stored(BROADCAST, "hi"));

        assertRejected(command("bye"), "CHAT_MESSAGE_ID_CONFLICT");
        assertThat(events).containsExactly("limit", "begin", "lock", "find", "rollback");
    }

    @Test
    void sameKeyOnDifferentBroadcastIsConflict() {
        givenExisting(stored(BROADCAST + 1, "hi"));

        assertRejected(command("hi"), "CHAT_MESSAGE_ID_CONFLICT");
    }

    @Test
    void uniqueViolationOfIdempotencyKeyIsConflictAfterRollback() {
        willThrow(new ChatMessageIdConflictException()).given(repository).append(any());

        assertRejected(command("hi"), "CHAT_MESSAGE_ID_CONFLICT");
        assertThat(events).endsWith("rollback");
    }

    // ---- 잠금 대기 한도 (CH-T049, CH-D021) ----

    @Test
    void lockTimeoutStopsWithoutFurtherQueriesAndIsBusyAfterRollback() {
        willAnswer(call -> {
            events.add("lock");
            throw new ChatMessageLockTimeoutException();
        }).given(repository).lockBroadcast(BROADCAST);

        assertRejected(command("hi"), "CHAT_SEND_BUSY");
        assertThat(events).containsExactly("limit", "begin", "lock", "rollback");
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("broadcastId=7").doesNotContain("hi");
        });
    }

    @Test
    void lockTimeoutDuringAppendIsAlsoBusy() {
        willThrow(new ChatMessageLockTimeoutException()).given(repository).append(any());

        assertRejected(command("hi"), "CHAT_SEND_BUSY");
        assertThat(events).endsWith("rollback");
    }

    @Test
    void errorCodesReuseExistingMeaning() {
        assertThat(ChatErrorCode.BROADCAST_NOT_LIVE.code()).isEqualTo("CHAT_BROADCAST_NOT_LIVE");
        assertThat(ChatErrorCode.MESSAGE_ID_CONFLICT.code()).isEqualTo("CHAT_MESSAGE_ID_CONFLICT");
        assertThat(ChatErrorCode.SEND_BUSY.code()).isEqualTo("CHAT_SEND_BUSY");
        assertThat(CommonErrorCode.INVALID_INPUT.code()).isEqualTo("COMMON_INVALID_INPUT");
    }

    // ---- 서버 과부하 (CH-T052, CH-D062·CH-D063) ----

    @Test
    void overloadIsCheckedBeforeRateLimitAndStorage() {
        pendingDeliveries = 5;

        assertRejected(command("hi"), "CHAT_SEND_BUSY");
        assertThat(events).isEmpty(); // 전송 횟수를 세지 않고 DB·전파도 쓰지 않는다
        assertThat(published).isEmpty();
    }

    @Test
    void belowOverloadThresholdSendsNormally() {
        pendingDeliveries = 4;

        assertThat(service.send(command("hi"))).isEqualTo(ChatSendResult.SENT);
        assertThat(events).startsWith("limit", "begin");
    }

    @Test
    void invalidContentIsReportedEvenWhenOverloaded() {
        pendingDeliveries = 5;

        assertRejected(command(" "), "COMMON_INVALID_INPUT");
        assertThat(events).isEmpty();
    }

    @Test
    void retryOfStoredMessageIsAlsoRejectedWhileOverloadedAndSucceedsAfterwards() { // CH-D063 (2)
        givenExisting(stored(BROADCAST, "hi"));
        pendingDeliveries = 5;
        assertRejected(command("hi"), "CHAT_SEND_BUSY");

        pendingDeliveries = 0;
        assertThat(service.send(command("hi"))).isEqualTo(ChatSendResult.DUPLICATE);
        assertThat(published).isEmpty();
    }

    // ---- 전송 제한 (CH-T020, CH-D025~CH-D027) ----

    @Test
    void rateLimitIsCheckedOnceForTheSenderOutsideAnyTransactionBeforeTheStorageLock() {
        service.send(command("hi"));

        assertThat(limiter.memberIds).containsExactly(SENDER);
        assertThat(limiter.transactionActiveAtCall).containsExactly(false);
        assertThat(events.indexOf("limit")).isLessThan(events.indexOf("begin"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "줄\n바꿈", "\uD800"})
    void invalidContentIsNotCounted(String content) {
        assertRejected(command(content), "COMMON_INVALID_INPUT");
        assertThat(limiter.memberIds).isEmpty();
    }

    @Test
    void overLimitIsTooManyRequestsWithoutStorageAccessOrPublish() {
        limiter.decision = false;

        assertRejected(command("hi"), "COMMON_TOO_MANY_REQUESTS");
        assertThat(events).containsExactly("limit");
        assertThat(published).isEmpty();
    }

    @Test
    void sameRetryOverLimitIsTooManyRequestsNotSilentSuccess() {
        givenExisting(stored(BROADCAST, "hi"));
        limiter.decision = false;

        assertRejected(command("hi"), "COMMON_TOO_MANY_REQUESTS");
        assertThat(events).containsExactly("limit");
    }

    @Test
    void sameRetryWithinLimitIsCountedAndThenSilentSuccess() {
        givenExisting(stored(BROADCAST, "hi"));

        assertThat(service.send(command("hi"))).isEqualTo(ChatSendResult.DUPLICATE);
        assertThat(limiter.memberIds).containsExactly(SENDER);
    }

    @Test
    void failuresAfterPassingTheLimitDoNotRefundIt() {
        willAnswer(call -> {
            events.add("status");
            return Optional.of(status(BroadcastState.ENDED));
        }).given(broadcasts).findStatus(BROADCAST);
        assertRejected(command("hi"), "CHAT_BROADCAST_NOT_LIVE");

        willThrow(new ChatMessageLockTimeoutException()).given(repository).lockBroadcast(BROADCAST);
        assertRejected(command("hi"), "CHAT_SEND_BUSY");

        // 포트에는 차감 복구 연산이 없다. 실패마다 한 번씩만 불렸고 다른 호출은 없다
        assertThat(limiter.memberIds).containsExactly(SENDER, SENDER);
    }

    @Test
    void unavailableLimiterIsFailClosedOnceWithoutRetryAndLogsOnlyTrackingInfo() {
        limiter.failure = new ChatSendRateLimitUnavailableException("org.example.RedisDown");

        assertRejected(command("비밀본문"), "COMMON_RATE_LIMIT_UNAVAILABLE");

        assertThat(limiter.memberIds).containsExactly(SENDER); // 자동 재호출 없음
        assertThat(events).containsExactly("limit");
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("memberId=42").contains("broadcastId=7")
                    .contains("org.example.RedisDown").doesNotContain("비밀본문").doesNotContain(KEY.toString());
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void rateLimitErrorCodesReuseGlobalCodes() {
        assertThat(CommonErrorCode.TOO_MANY_REQUESTS.code()).isEqualTo("COMMON_TOO_MANY_REQUESTS");
        assertThat(CommonErrorCode.RATE_LIMIT_UNAVAILABLE.code()).isEqualTo("COMMON_RATE_LIMIT_UNAVAILABLE");
    }

    /** 전송 제한 포트 대역. 호출 회원·호출 때 트랜잭션 활성 여부를 남기고, 정한 결과를 돌려준다. */
    private static final class RecordingRateLimiter implements ChatSendRateLimiter {

        private final List<String> events;
        private final List<Long> memberIds = new ArrayList<>();
        private final List<Boolean> transactionActiveAtCall = new ArrayList<>();
        private boolean decision = true;
        private ChatSendRateLimitUnavailableException failure;

        RecordingRateLimiter(List<String> events) {
            this.events = events;
        }

        @Override
        public boolean tryAcquire(long memberId) {
            events.add("limit");
            memberIds.add(memberId);
            transactionActiveAtCall.add(TransactionSynchronizationManager.isActualTransactionActive());
            if (failure != null) {
                throw failure;
            }
            return decision;
        }
    }
}
