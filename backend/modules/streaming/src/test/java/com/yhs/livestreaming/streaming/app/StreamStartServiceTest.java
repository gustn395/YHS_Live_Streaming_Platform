package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ErrorCode;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 송출 준비 흐름(ST-D020 (1)·ST-D023). ST-T001(발급·응답), ST-T002(거부 응답 매핑), ST-T038(CONNECTING 고착 분기: 만료 전·PUBLISHING·
 * UNKNOWN·ABSENT). 재연결은 ST-T017·ST-T018(거부 코드), ST-T043(옛 세션 대체). 트랜잭션 안 재확인과 경쟁은 StreamSessionServiceIntegrationTest(PostgreSQL)가 본다.
 */
class StreamStartServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";
    private static final UUID OLD = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String CONNECTION = "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b";
    private static final PublishProperties PROPERTIES = new PublishProperties("auth-secret-0123456789abcdefghijk",
            "api-secret-0123456789abcdefghijklm", null, null, null);

    private final FakeSessions sessions = new FakeSessions();
    private final FakeBroadcasts broadcasts = new FakeBroadcasts();
    private final FakeMedia media = new FakeMedia();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        broadcasts.allowance = PublishAllowance.ALLOWED;
        broadcasts.status = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.READY, null, PATH_ID);
    }

    private StreamStartService service() {
        StreamSessionService sessionService = new StreamSessionService(sessions, clock,
                TransactionOperations.withoutTransaction());
        return new StreamStartService(broadcasts, sessions, sessionService, media, PROPERTIES, clock);
    }

    // ---- 발급 (ST-T001, ST-D020 (1)·(2)) ----

    @Test
    void startCreatesPreparingSessionAndReturnsCredentialOnlyAsPlainValue() {
        StartedStream started = service().start(BROADCAST, OWNER);

        assertThat(started.broadcastId()).isEqualTo(BROADCAST);
        assertThat(started.publishUrl()).isEqualTo("https://localhost:8443/live/" + PATH_ID + "/whip");
        assertThat(started.credentialExpiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(started.publishCredential()).matches("[A-Za-z0-9_-]{43}");
        StreamSession stored = sessions.saved.get(sessions.saved.size() - 1);
        assertThat(stored.getId()).isEqualTo(started.streamSessionId());
        assertThat(stored.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(stored.getBroadcastId()).isEqualTo(BROADCAST);
        assertThat(stored.getPublisherId()).isEqualTo(OWNER);
        assertThat(PublishCredentials.hashOf(started.publishCredential())).contains(stored.getCredentialHash());
        assertThat(stored.getCredentialHash()).isNotEqualTo(started.publishCredential());
        assertThat(started.toString()).doesNotContain(started.publishCredential());
        assertThat(media.queries).isEmpty();
    }

    @Test
    void credentialExpiryIsTruncatedToMicrosSoResponseMatchesStoredValue() { // CodeRabbit R6, DB timestamptz 정밀도
        Clock nanoClock = Clock.fixed(NOW.plusNanos(123_456_789), ZoneOffset.UTC);
        StreamSessionService sessionService = new StreamSessionService(sessions, nanoClock,
                TransactionOperations.withoutTransaction());
        StartedStream started = new StreamStartService(broadcasts, sessions, sessionService, media, PROPERTIES, nanoClock)
                .start(BROADCAST, OWNER);

        StreamSession stored = sessions.saved.get(sessions.saved.size() - 1);
        assertThat(started.credentialExpiresAt()).isEqualTo(NOW.plusSeconds(300).plusNanos(123_456_000));
        assertThat(started.credentialExpiresAt()).isEqualTo(stored.getCredentialExpiresAt());
    }

    @Test
    void existingPreparingIsReplacedWithoutMediaQuery() {
        sessions.valid = StreamSession.prepare(OLD, BROADCAST, OWNER, "1".repeat(64), NOW.plusSeconds(10));

        service().start(BROADCAST, OWNER);

        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(media.queries).isEmpty();
    }

    // ---- 거부 응답 (ST-T002, ST-D023 (1)) ----

    @Test
    void missingBroadcastIs404() {
        broadcasts.allowance = PublishAllowance.NOT_FOUND;
        assertRejected(StreamingErrorCode.BROADCAST_NOT_FOUND);
    }

    @ParameterizedTest
    @EnumSource(value = PublishAllowance.class, names = {"NOT_OWNER", "MEMBER_INACTIVE"})
    void notOwnerOrInactiveMemberIs403(PublishAllowance allowance) {
        broadcasts.allowance = allowance;
        assertRejected(CommonErrorCode.ACCESS_DENIED);
    }

    @ParameterizedTest
    @EnumSource(value = PublishAllowance.class, names = {"ALREADY_LIVE", "ENDED", "RECONNECT_DEADLINE_PASSED"})
    void notStartableStateIs409(PublishAllowance allowance) {
        broadcasts.allowance = allowance;
        assertRejected(StreamingErrorCode.STREAM_NOT_STARTABLE);
    }

    @Test
    void allowedButInterruptedIsNotStartable() { // 재연결 API만 받는다(ST-D035)
        broadcasts.status = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.INTERRUPTED, NOW.plusSeconds(60),
                PATH_ID);
        assertRejected(StreamingErrorCode.STREAM_NOT_STARTABLE);
    }

    @Test
    void broadcastDeletedBetweenChecksIs404() {
        broadcasts.status = null;
        assertRejected(StreamingErrorCode.BROADCAST_NOT_FOUND);
    }

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"ACTIVE", "STOPPING"})
    void activeOrStoppingSessionIsInUse(StreamSessionStatus status) {
        StreamSession old = connecting(NOW.minusSeconds(60));
        old.markActive(NOW.minusSeconds(30));
        if (status == StreamSessionStatus.STOPPING) {
            old.requestStop();
        }
        sessions.valid = old;

        assertRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(media.queries).isEmpty();
        assertThat(old.getStatus()).isEqualTo(status);
    }

    @Test
    void concurrentConflictIs409Conflict() {
        sessions.conflictOnFlush = true;
        assertRejected(StreamingErrorCode.STREAM_SESSION_CONFLICT);
    }

    // ---- CONNECTING 고착 (ST-T038, ST-D023 (2)) ----

    @Test
    void unexpiredConnectingIsInUseWithoutMediaQuery() {
        sessions.valid = connecting(NOW.plusNanos(1_000));

        assertRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(media.queries).isEmpty();
        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @Test
    void mediaServerOutageOnStartIs503AndKeepsSession() { // ST-T023, ST-D043
        sessions.valid = connecting(NOW);
        media.state = PublishSessionState.UNAVAILABLE;

        assertRejected(StreamingErrorCode.MEDIA_SERVER_UNAVAILABLE);
        assertThat(StreamingErrorCode.MEDIA_SERVER_UNAVAILABLE.status().value()).isEqualTo(503);
        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"CONNECTING", "ACTIVE"})
    void mediaServerOutageOnReconnectIs503AndKeepsSession(StreamSessionStatus oldStatus) { // ST-T023, ST-D043
        interrupted();
        sessions.valid = old(oldStatus);
        media.state = PublishSessionState.UNAVAILABLE;

        assertReconnectRejected(StreamingErrorCode.MEDIA_SERVER_UNAVAILABLE);
        assertThat(sessions.valid.getStatus()).isEqualTo(oldStatus);
    }

    @Test
    void broadcastEndedDuringOutageIsReportedAsItsState() { // 조회 뒤 다시 확인한 방송 상태가 먼저다(ST-D033 (3))
        interrupted();
        sessions.valid = old(StreamSessionStatus.ACTIVE);
        media.state = PublishSessionState.UNAVAILABLE;
        media.onQuery = () -> broadcasts.allowance = PublishAllowance.ENDED;

        assertReconnectRejected(StreamingErrorCode.STREAM_NOT_RECONNECTABLE);
    }

    @ParameterizedTest
    @EnumSource(value = PublishSessionState.class, names = {"PUBLISHING", "UNKNOWN"})
    void expiredConnectingStillPublishingOrUnknownIsInUse(PublishSessionState state) {
        sessions.valid = connecting(NOW);
        media.state = state;

        assertRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(media.queries).containsExactly(UUID.fromString(CONNECTION));
        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @Test
    void expiredConnectingAbsentOnMediaServerIsFailedAndReplaced() {
        sessions.valid = connecting(NOW);
        media.state = PublishSessionState.ABSENT;

        StartedStream started = service().start(BROADCAST, OWNER);

        assertThat(media.queries).containsExactly(UUID.fromString(CONNECTION));
        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(sessions.saved.get(sessions.saved.size() - 1).getId()).isEqualTo(started.streamSessionId());
    }

    @Test
    void connectingWithMalformedConnectionIdIsInUseWithoutMediaQuery() {
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, OWNER, "1".repeat(64), NOW.minusSeconds(60));
        old.markConnecting("mtx-1");
        sessions.valid = old;

        assertRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(media.queries).isEmpty();
    }

    @Test
    void mediaQueryHappensOutsideWriteTransaction() {
        sessions.valid = connecting(NOW);
        media.state = PublishSessionState.ABSENT;
        List<String> order = new ArrayList<>();
        media.onQuery = () -> order.add("media");
        StreamSessionService sessionService = new StreamSessionService(sessions, clock, recording(order));

        new StreamStartService(broadcasts, sessions, sessionService, media, PROPERTIES, clock).start(BROADCAST, OWNER);

        assertThat(order).containsExactly("media", "tx-begin", "tx-end");
    }

    // ---- 재연결 (ST-D033~ST-D035) ----

    private void interrupted() {
        broadcasts.status = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.INTERRUPTED, NOW.plusSeconds(60),
                PATH_ID);
    }

    @Test
    void reconnectIssuesNewPreparingSessionForInterruptedBroadcast() {
        interrupted();

        StartedStream started = service().reconnect(BROADCAST, OWNER);

        StreamSession stored = sessions.saved.get(sessions.saved.size() - 1);
        assertThat(stored.getId()).isEqualTo(started.streamSessionId());
        assertThat(stored.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(PublishCredentials.hashOf(started.publishCredential())).contains(stored.getCredentialHash());
        assertThat(started.publishUrl()).isEqualTo("https://localhost:8443/live/" + PATH_ID + "/whip");
        assertThat(started.credentialExpiresAt()).isEqualTo(NOW.plusSeconds(300)); // 마감으로 줄이지 않는다(ST-D034)
        assertThat(media.queries).isEmpty();
    }

    @Test
    void reconnectReplacesPreparingWithoutMediaQuery() {
        interrupted();
        sessions.valid = StreamSession.prepare(OLD, BROADCAST, OWNER, "1".repeat(64), NOW.plusSeconds(10));

        service().reconnect(BROADCAST, OWNER);

        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(media.queries).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"NOT_FOUND,BROADCAST_NOT_FOUND", "ALREADY_LIVE,STREAM_NOT_RECONNECTABLE",
            "ENDED,STREAM_NOT_RECONNECTABLE", "RECONNECT_DEADLINE_PASSED,STREAM_RECONNECT_EXPIRED"})
    void reconnectRefusalFollowsBroadcastAllowance(PublishAllowance allowance, StreamingErrorCode expected) {
        interrupted();
        sessions.valid = connecting(NOW.plusSeconds(200));
        broadcasts.allowance = allowance;

        assertReconnectRejected(expected);
        assertThat(media.queries).isEmpty(); // 권한·마감 확인 전에 MediaMTX를 부르지 않는다
    }

    @ParameterizedTest
    @EnumSource(value = PublishAllowance.class, names = {"NOT_OWNER", "MEMBER_INACTIVE"})
    void reconnectByNotOwnerOrInactiveMemberIs403(PublishAllowance allowance) {
        interrupted();
        sessions.valid = connecting(NOW.plusSeconds(200));
        broadcasts.allowance = allowance;

        assertReconnectRejected(CommonErrorCode.ACCESS_DENIED);
        assertThat(media.queries).isEmpty();
    }

    @Test
    void reconnectOfReadyBroadcastIsNotReconnectable() {
        assertReconnectRejected(StreamingErrorCode.STREAM_NOT_RECONNECTABLE);
    }

    @Test
    void reconnectOfBroadcastDeletedBetweenChecksIs404() {
        broadcasts.status = null;
        assertReconnectRejected(StreamingErrorCode.BROADCAST_NOT_FOUND);
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,FAILED", "ACTIVE,CLOSED"})
    void reconnectReplacesSessionAbsentOnMediaServerAtOnce(StreamSessionStatus oldStatus, StreamSessionStatus ended) {
        interrupted();
        sessions.valid = old(oldStatus); // 자격증명 만료 전
        media.state = PublishSessionState.ABSENT;

        StartedStream started = service().reconnect(BROADCAST, OWNER);

        assertThat(media.queries).containsExactly(UUID.fromString(CONNECTION));
        assertThat(sessions.valid.getStatus()).isEqualTo(ended);
        assertThat(sessions.saved.get(sessions.saved.size() - 1).getId()).isEqualTo(started.streamSessionId());
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,PUBLISHING", "CONNECTING,UNKNOWN", "ACTIVE,PUBLISHING", "ACTIVE,UNKNOWN"})
    void reconnectKeepsSessionStillPublishingOrUnknown(StreamSessionStatus oldStatus, PublishSessionState state) {
        interrupted();
        sessions.valid = old(oldStatus);
        media.state = state;

        assertReconnectRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(media.queries).containsExactly(UUID.fromString(CONNECTION));
        assertThat(sessions.valid.getStatus()).isEqualTo(oldStatus);
    }

    @Test
    void reconnectKeepsStoppingSession() {
        interrupted();
        sessions.valid = old(StreamSessionStatus.STOPPING);
        media.state = PublishSessionState.ABSENT;

        assertReconnectRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(media.queries).isEmpty();
        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.STOPPING);
    }

    @Test
    void reconnectWithMalformedConnectionIdIsInUseWithoutMediaQuery() {
        interrupted();
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, OWNER, "1".repeat(64), NOW.minusSeconds(60));
        old.markConnecting("mtx-1");
        sessions.valid = old;
        media.state = PublishSessionState.ABSENT;

        assertReconnectRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(media.queries).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"RECONNECT_DEADLINE_PASSED,STREAM_RECONNECT_EXPIRED", "ALREADY_LIVE,STREAM_NOT_RECONNECTABLE",
            "ENDED,STREAM_NOT_RECONNECTABLE", "NOT_FOUND,BROADCAST_NOT_FOUND"})
    void reconnectRechecksAllowanceAfterMediaQuery(PublishAllowance changed, StreamingErrorCode expected) {
        interrupted();
        sessions.valid = old(StreamSessionStatus.ACTIVE);
        media.state = PublishSessionState.ABSENT;
        media.onQuery = () -> broadcasts.allowance = changed;

        assertReconnectRejected(expected);
        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    @Test
    void reconnectKeepsSessionThatChangedDuringMediaQuery() {
        interrupted();
        sessions.valid = old(StreamSessionStatus.CONNECTING);
        media.state = PublishSessionState.ABSENT;
        media.onQuery = () -> sessions.valid.markActive(NOW);

        assertReconnectRejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
        assertThat(sessions.valid.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    @ParameterizedTest
    @CsvSource({"ABSENT,STREAM_SESSION_CONFLICT", "UNKNOWN,STREAM_SESSION_IN_USE"})
    void reconnectDoesNotReplaceSessionAnotherReconnectJustCreated(PublishSessionState state,
                                                                   StreamingErrorCode expected) { // ST-T044
        interrupted();
        sessions.valid = old(StreamSessionStatus.ACTIVE);
        media.state = state;
        StreamSession winner = StreamSession.prepare(UUID.randomUUID(), BROADCAST, OWNER, "2".repeat(64),
                NOW.plusSeconds(300));
        media.onQuery = () -> sessions.valid = winner;

        assertReconnectRejected(expected);
        assertThat(winner.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
    }

    @Test
    void reconnectProceedsWhenOldSessionEndedDuringMediaQuery() {
        interrupted();
        sessions.valid = old(StreamSessionStatus.ACTIVE);
        media.state = PublishSessionState.ABSENT;
        media.onQuery = () -> sessions.valid.close(NOW);

        assertThat(service().reconnect(BROADCAST, OWNER).streamSessionId()).isNotNull();
        assertThat(sessions.saved).hasSize(1);
    }

    @Test
    void reconnectMediaQueryHappensOutsideWriteTransaction() {
        interrupted();
        sessions.valid = old(StreamSessionStatus.ACTIVE);
        media.state = PublishSessionState.ABSENT;
        List<String> order = new ArrayList<>();
        media.onQuery = () -> order.add("media");
        StreamSessionService sessionService = new StreamSessionService(sessions, clock, recording(order));

        new StreamStartService(broadcasts, sessions, sessionService, media, PROPERTIES, clock)
                .reconnect(BROADCAST, OWNER);

        assertThat(order).containsExactly("media", "tx-begin", "tx-end");
    }

    private static TransactionOperations recording(List<String> order) {
        return new TransactionOperations() {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                order.add("tx-begin");
                T result = action.doInTransaction(null);
                order.add("tx-end");
                return result;
            }
        };
    }

    private StreamSession old(StreamSessionStatus status) {
        StreamSession old = connecting(NOW.plusSeconds(200));
        if (status != StreamSessionStatus.CONNECTING) {
            old.markActive(NOW.minusSeconds(30));
        }
        if (status == StreamSessionStatus.STOPPING) {
            old.requestStop();
        }
        return old;
    }

    private void assertReconnectRejected(ErrorCode expected) {
        assertThatThrownBy(() -> service().reconnect(BROADCAST, OWNER))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(expected));
        assertThat(sessions.saved).isEmpty();
    }

    private StreamSession connecting(Instant credentialExpiresAt) {
        StreamSession old = StreamSession.prepare(OLD, BROADCAST, OWNER, "1".repeat(64), credentialExpiresAt);
        old.markConnecting(CONNECTION);
        return old;
    }

    private void assertRejected(ErrorCode expected) {
        int savedBefore = sessions.saved.size();
        assertThatThrownBy(() -> service().start(BROADCAST, OWNER))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(expected));
        if (expected != StreamingErrorCode.STREAM_SESSION_CONFLICT) {
            assertThat(sessions.saved).hasSize(savedBefore);
        }
    }

    private static final class FakeSessions implements StreamSessionRepository {
        StreamSession valid;
        final List<StreamSession> saved = new ArrayList<>();
        boolean conflictOnFlush;

        @Override
        public StreamSession save(StreamSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StreamSession saveAndFlush(StreamSession session) {
            if (conflictOnFlush) {
                throw new StreamSessionConflictException(new RuntimeException("unique"));
            }
            saved.add(session);
            return session;
        }

        @Override
        public Optional<StreamSession> findById(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
            return Optional.ofNullable(valid).filter(StreamSession::isValid);
        }

        @Override
        public java.util.List<StreamSession> findByConnectionId(String connectionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<StreamSession> findByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<StreamSession> findConnectedAfter(UUID after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<StreamSession> findExpiredPreparingAfter(java.time.Instant now, UUID after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findByCredentialHash(String credentialHash) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeBroadcasts implements BroadcastQueryApi {
        PublishAllowance allowance;
        BroadcastStatusView status;

        @Override
        public Optional<BroadcastStatusView> findStatus(long broadcastId) {
            return broadcastId == BROADCAST ? Optional.ofNullable(status) : Optional.empty();
        }

        @Override
        public Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<com.yhs.livestreaming.broadcast.app.api.LiveBroadcast> findLiveBroadcasts(long after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PublishAllowance checkPublishAllowance(long broadcastId, long memberId) {
            return allowance;
        }
    }

    private static final class FakeMedia implements MediaSessionReader {
        PublishSessionState state = PublishSessionState.UNKNOWN;
        final List<UUID> queries = new ArrayList<>();
        Runnable onQuery = () -> { };

        @Override
        public PublishSessionState findPathPublisher(String streamPathId, UUID connectionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<List<UUID>> findPublishingConnections() {
            throw new UnsupportedOperationException();
        }

        @Override
        public PublishSessionState findPublishSession(UUID connectionId) {
            queries.add(connectionId);
            onQuery.run();
            return state;
        }
    }
}
