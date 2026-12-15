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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 메시지 삭제 유스케이스(CH-D034~CH-D037, CH-T023·CH-T024). 포트는 대역이고 호출·트랜잭션·발행을 한 순서 목록에 남겨 "방송 → 메시지 →
 * 권한 → 조건부 삭제 → 커밋 → 발행"을 확인한다. 실제 조건부 UPDATE와 동시 삭제는 out·app 통합 테스트가 맡는다.
 */
class ChatDeleteServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00.123456789Z");
    private static final Instant NOW_MICROS = Instant.parse("2026-12-15T10:00:00.123456Z");
    private static final Duration RETENTION = Duration.ofDays(30);
    private static final Instant CUTOFF = NOW_MICROS.minus(RETENTION);
    private static final long BROADCAST = 7L;
    private static final long MESSAGE = 1001L;
    private static final long OWNER = 1L;
    private static final long SENDER = 42L;
    private static final long STRANGER = 99L;

    private final List<String> events = new ArrayList<>();
    private final ChatMessageRepository repository = mock(ChatMessageRepository.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final Clock clock = mock(Clock.class);

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        given(clock.instant()).willReturn(NOW);
        given(broadcasts.findStatus(BROADCAST)).willAnswer(call -> {
            events.add("status");
            return Optional.of(new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.LIVE, null, "a".repeat(32)));
        });
        stubMessage(message(BROADCAST, NOW.minusSeconds(10)));
        given(repository.markDeleted(anyLong(), anyLong(), any())).willAnswer(call -> {
            events.add("update");
            return true;
        });
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(ChatDeleteService.class)).addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        ((Logger) LoggerFactory.getLogger(ChatDeleteService.class)).detachAppender(logs);
    }

    private ChatDeleteService service(ChatDeletionPublisher publisher, PlatformTransactionManager transactions) {
        return new ChatDeleteService(repository, broadcasts, publisher, new ChatRetentionProperties(RETENTION),
                transactions, clock);
    }

    private ChatDeleteService service(ChatDeletionPublisher publisher) {
        return service(publisher, new RecordingTransactionManager(events));
    }

    private ChatDeleteService service() {
        return service((broadcastId, messageId) -> events.add("publish " + broadcastId + "/" + messageId));
    }

    private static ChatMessage message(long broadcastId, Instant createdAt) {
        ChatMessage message = ChatMessage.text(broadcastId, SENDER, UUID.randomUUID(), MessageContent.of("비밀본문"),
                createdAt);
        ReflectionTestUtils.setField(message, "id", MESSAGE);
        return message;
    }

    private void stubMessage(ChatMessage message) {
        willAnswer(call -> {
            events.add("find");
            return Optional.ofNullable(message);
        }).given(repository).findById(MESSAGE);
    }

    private void assertRejected(long memberId, String code) {
        assertThatThrownBy(() -> service().delete(BROADCAST, MESSAGE, memberId))
                .isInstanceOfSatisfying(BusinessException.class,
                        rejected -> assertThat(rejected.errorCode().code()).isEqualTo(code));
        assertThat(events).doesNotContain("update").endsWith("rollback");
    }

    @Test
    void senderDeletesThenPublishesAfterCommit() {
        service().delete(BROADCAST, MESSAGE, SENDER);

        assertThat(events).containsExactly("begin", "status", "find", "update", "commit", "publish 7/1001");
        verify(repository).markDeleted(BROADCAST, MESSAGE, NOW_MICROS);
    }

    @Test
    void broadcastOwnerDeletes() {
        service().delete(BROADCAST, MESSAGE, OWNER);

        assertThat(events).contains("update", "publish 7/1001");
    }

    @Test
    void requestThatChangesNothingSucceedsWithoutPublishing() { // CH-D034 (1)·(3)
        willAnswer(call -> { // given(mock.호출())로 다시 스텁하면 앞선 Answer가 실행돼 순서 목록이 오염된다
            events.add("update");
            return false;
        }).given(repository).markDeleted(anyLong(), anyLong(), any());

        service().delete(BROADCAST, MESSAGE, SENDER);

        assertThat(events).containsExactly("begin", "status", "find", "update", "commit");
    }

    @Test
    void missingBroadcastIsNotFoundBeforeMessageIsRead() {
        willReturn(Optional.empty()).given(broadcasts).findStatus(BROADCAST);

        assertRejected(SENDER, "BROADCAST_NOT_FOUND");
        assertThat(events).doesNotContain("find");
    }

    @Test
    void missingOrOtherBroadcastMessageIsNotFoundBeforePermission() {
        stubMessage(null);
        assertRejected(STRANGER, "CHAT_MESSAGE_NOT_FOUND");

        stubMessage(message(BROADCAST + 1, NOW));
        assertRejected(STRANGER, "CHAT_MESSAGE_NOT_FOUND");
        assertRejected(SENDER, "CHAT_MESSAGE_NOT_FOUND");
    }

    @Test
    void otherMemberIsDeniedEvenWhenAlreadyDeleted() { // CH-D034 (2)
        assertRejected(STRANGER, "AUTH_ACCESS_DENIED");

        ChatMessage deleted = message(BROADCAST, NOW.minusSeconds(10));
        ReflectionTestUtils.setField(deleted, "deletedAt", NOW.minusSeconds(5));
        stubMessage(deleted);
        assertRejected(STRANGER, "AUTH_ACCESS_DENIED");
    }

    @Test
    void expiryUsesSameBoundaryAsHistoryAndReadsClockOnce() { // CH-D013, CH-D035 (3)
        stubMessage(message(BROADCAST, CUTOFF));
        assertRejected(SENDER, "CHAT_MESSAGE_NOT_FOUND");
        stubMessage(message(BROADCAST, CUTOFF.minusNanos(1000)));
        assertRejected(SENDER, "CHAT_MESSAGE_NOT_FOUND");
        verify(clock, times(2)).instant(); // 요청마다 한 번

        stubMessage(message(BROADCAST, CUTOFF.plusNanos(1000)));
        service().delete(BROADCAST, MESSAGE, SENDER);
        assertThat(events).endsWith("update", "commit", "publish 7/1001");
        verify(clock, times(3)).instant();
    }

    @Test
    void alreadyDeletedButExpiredMessageIsNotFound() { // CH-D035 (3)
        ChatMessage deleted = message(BROADCAST, CUTOFF);
        ReflectionTestUtils.setField(deleted, "deletedAt", NOW.minusSeconds(5));
        stubMessage(deleted);

        assertRejected(SENDER, "CHAT_MESSAGE_NOT_FOUND");
    }

    @Test
    void failedUpdateRollsBackAndIsNotPublished() { // CH-D037 (1)
        willThrow(new IllegalStateException("db")).given(repository).markDeleted(anyLong(), anyLong(), any());

        assertThatThrownBy(() -> service().delete(BROADCAST, MESSAGE, SENDER))
                .isInstanceOf(IllegalStateException.class);

        assertThat(events).containsExactly("begin", "status", "find", "rollback");
    }

    @Test
    void failedCommitIsNotPublished() { // CH-D037 (1): 갱신이 성공해도 커밋이 실패하면 알리지 않는다
        PlatformTransactionManager failingCommit = mock(PlatformTransactionManager.class);
        given(failingCommit.getTransaction(any())).willReturn(new SimpleTransactionStatus(true));
        willThrow(new TransactionSystemException("commit")).given(failingCommit).commit(any());
        ChatDeleteService service = service((broadcastId, messageId) -> events.add("publish"), failingCommit);

        assertThatThrownBy(() -> service.delete(BROADCAST, MESSAGE, SENDER))
                .isInstanceOf(TransactionSystemException.class);

        assertThat(events).containsExactly("status", "find", "update");
    }

    @Test
    void publishFailureKeepsDeletionAndLogsOnlyTrackingIds() { // CH-D037 (3), CH-D039
        service((broadcastId, messageId) -> {
            throw new IllegalStateException("broker failed for 비밀본문");
        }).delete(BROADCAST, MESSAGE, SENDER);

        assertThat(events).containsExactly("begin", "status", "find", "update", "commit");
        assertThat(logs.list).hasSize(1);
        ILoggingEvent event = logs.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("broadcastId=7").contains("messageId=1001")
                .doesNotContain("비밀본문").doesNotContain("42");
        assertThat(event.getThrowableProxy()).isNull();
    }

    @Test
    void callInsideTransactionIsRejected() { // 커밋 전에 발행되지 않게 한다
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service().delete(BROADCAST, MESSAGE, SENDER))
                    .isInstanceOf(IllegalTransactionStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertThat(events).isEmpty();
    }
}
