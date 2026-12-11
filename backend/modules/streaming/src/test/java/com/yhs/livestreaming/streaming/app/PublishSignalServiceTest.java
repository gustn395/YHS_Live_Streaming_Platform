package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 송출 신호 처리(ST-D025~ST-D027). ST-T007(송출 확인 결과별 처리), ST-T008(끊김), ST-T009(중복), ST-T010(역전·과거 세션),
 * ST-T041(실패 뒤 재전송). 실제 커밋 경쟁은 PostgreSQL 통합 테스트가 본다.
 */
class PublishSignalServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";
    private static final String PATH = "live/" + PATH_ID;
    private static final UUID SESSION = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String CONNECTION = "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b";

    private final FakeSessions sessions = new FakeSessions();
    private final FakeBroadcasts broadcasts = new FakeBroadcasts();
    private final List<String> calls = new ArrayList<>();
    private final FakeTransitions transitions = new FakeTransitions();
    private Supplier<MediaKickResult> kickResult = () -> MediaKickResult.STOPPED;
    private boolean inTransaction;
    private final MediaSessionKicker media = connectionId -> {
        assertThat(inTransaction).as("kick은 트랜잭션 밖에서").isFalse();
        calls.add("kick:" + connectionId);
        return kickResult.get();
    };
    private StreamSession session;

    @BeforeEach
    void setUp() {
        session = connecting(SESSION, "a");
    }

    private StreamSession connecting(UUID id, String hashChar) {
        StreamSession created = StreamSession.prepare(id, BROADCAST, OWNER, hashChar.repeat(64), NOW.plusSeconds(300));
        created.markConnecting(CONNECTION);
        sessions.byId.put(id, created);
        return created;
    }

    private PublishSignalResult send(String event, String type, String id, String path) {
        return new PublishSignalService(sessions, broadcasts, transitions, media, Clock.fixed(NOW, ZoneOffset.UTC),
                transactions()).handle(new PublishSignal(event, type, id, path));
    }

    private TransactionOperations transactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                inTransaction = true;
                try {
                    return TransactionOperations.withoutTransaction().execute(action);
                } finally {
                    inTransaction = false;
                }
            }
        };
    }

    private PublishSignalResult available() {
        return send("available", "webRTCSession", CONNECTION, PATH);
    }

    private PublishSignalResult unavailable() {
        return send("unavailable", "webRTCSession", CONNECTION, PATH);
    }

    private void assertUntouched() {
        assertThat(calls).isEmpty();
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(sessions.flushes).isZero();
    }

    // ---- 신호 형식 검증 (ST-T011) ----

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"ready", "AVAILABLE", "available "})
    void unknownEventIsInvalid(String event) {
        assertThat(send(event, "webRTCSession", CONNECTION, PATH)).isEqualTo(PublishSignalResult.INVALID);
        assertUntouched();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"rtspSession", "webrtcsession"})
    void otherSourceTypeIsInvalid(String type) {
        assertThat(send("available", type, CONNECTION, PATH)).isEqualTo(PublishSignalResult.INVALID);
        assertUntouched();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"abc", "1-1-1-1-1", "6b1f2a3c4d5e4f608a7b9c0d1e2f3a4b"})
    void nonCanonicalConnectionIdIsInvalid(String id) {
        assertThat(send("available", "webRTCSession", id, PATH)).isEqualTo(PublishSignalResult.INVALID);
        assertUntouched();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"live/x", PATH_ID, PATH + "/whip", "live/0123456789ABCDEF0123456789ABCDEF"})
    void malformedPathIsInvalid(String path) {
        assertThat(send("available", "webRTCSession", CONNECTION, path)).isEqualTo(PublishSignalResult.INVALID);
        assertUntouched();
    }

    @ParameterizedTest
    @ValueSource(strings = {"available", "unavailable"})
    void pathOfAnotherBroadcastIsInvalid(String event) {
        assertThat(send(event, "webRTCSession", CONNECTION, "live/" + "f".repeat(32))).isEqualTo(PublishSignalResult.INVALID);
        assertUntouched();
    }

    @Test
    void uppercaseConnectionIdMatchesStoredLowercase() {
        assertThat(send("available", "webRTCSession", CONNECTION.toUpperCase(), PATH)).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    // ---- 세션 식별 ----

    @ParameterizedTest
    @ValueSource(strings = {"available", "unavailable"})
    void unknownConnectionIsHandledWithoutChange(String event) {
        assertThat(send(event, "webRTCSession", UUID.randomUUID().toString(), PATH)).isEqualTo(PublishSignalResult.HANDLED);
        assertUntouched();
    }

    @ParameterizedTest
    @ValueSource(strings = {"available", "unavailable"})
    void lookupFailureIsRetry(String event) {
        sessions.failLookup = true;
        assertThat(send(event, "webRTCSession", CONNECTION, PATH)).isEqualTo(PublishSignalResult.RETRY);
        assertUntouched();
    }

    @ParameterizedTest
    @ValueSource(strings = {"available", "unavailable"})
    void ambiguousConnectionChangesNothing(String event) {
        StreamSession other = connecting(UUID.randomUUID(), "b");
        assertThat(send(event, "webRTCSession", CONNECTION, PATH)).isEqualTo(PublishSignalResult.AMBIGUOUS);
        assertUntouched();
        assertThat(other.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    // ---- 시작 신호 (ST-T007) ----

    @ParameterizedTest
    @EnumSource(value = BroadcastTransitionResult.class, names = {"CHANGED", "ALREADY_APPLIED"})
    void confirmedPublishBecomesActive(BroadcastTransitionResult result) {
        transitions.confirm = result;
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(session.getStartedAt()).isEqualTo(NOW);
        assertThat(calls).containsExactly("confirm:10:20:" + SESSION);
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastTransitionResult.class,
            names = {"REJECTED", "STALE_IGNORED", "NOT_FOUND", "NOT_OWNER", "MEMBER_INACTIVE"})
    void refusedPublishFailsSessionThenInterruptsAndKicksIt(BroadcastTransitionResult result) { // ST-D027
        transitions.confirm = result;
        transitions.statusAtInterrupt = () -> assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(calls).containsExactly("confirm:10:20:" + SESSION, "interrupt:10:" + SESSION,
                "kick:" + CONNECTION);
    }

    @Test
    void confirmConflictIsRetryAndKeepsConnecting() {
        transitions.confirm = BroadcastTransitionResult.CONFLICT;
        assertThat(available()).isEqualTo(PublishSignalResult.RETRY);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @Test
    void confirmExceptionIsRetryAndKeepsConnecting() {
        transitions.confirmError = new IllegalArgumentException("clock went back");
        assertThat(available()).isEqualTo(PublishSignalResult.RETRY);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @Test
    void deletedBroadcastRefusesPublish() {
        broadcasts.status = null;
        transitions.confirm = BroadcastTransitionResult.NOT_FOUND;
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
    }

    @Test
    void activeSaveFailureAfterConfirmIsFinishedByResend() { // ST-T041
        sessions.conflictOnce = true;
        assertThat(available()).isEqualTo(PublishSignalResult.RETRY);
        // 저장이 롤백됐으므로 다음 조회는 CONNECTING이다
        session = connecting(SESSION, "a");
        transitions.confirm = BroadcastTransitionResult.ALREADY_APPLIED;
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void duplicateAvailableOnActiveOrStoppingDoesNothing(boolean stopping) { // ST-T009
        session.markActive(NOW);
        if (stopping) {
            session.requestStop();
        }
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(calls).isEmpty();
        assertThat(sessions.flushes).isZero();
    }

    // ---- 역전 (ST-T010) ----

    @Test
    void lateAvailableOnEndedSessionInterruptsAndKicksThatSession() {
        session.fail(NOW);
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(calls).containsExactly("interrupt:10:" + SESSION, "kick:" + CONNECTION);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastTransitionResult.class, names = {"CHANGED", "REJECTED"})
    void sessionEndedDuringConfirmIsCompensated(BroadcastTransitionResult result) {
        transitions.confirm = result;
        transitions.duringConfirm = () -> session.fail(NOW);
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(calls).containsExactly("confirm:10:20:" + SESSION, "interrupt:10:" + SESSION, "kick:" + CONNECTION);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
    }

    @Test
    void refusalDoesNotDowngradeSessionActivatedByDuplicate() {
        transitions.confirm = BroadcastTransitionResult.MEMBER_INACTIVE;
        transitions.duringConfirm = () -> session.markActive(NOW);
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedCompensationIsRetriedByResend(boolean exception) { // ST-T041
        transitions.duringConfirm = () -> session.fail(NOW);
        failInterrupt(exception);
        assertThat(available()).isEqualTo(PublishSignalResult.RETRY);

        healInterrupt();
        calls.clear();
        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(calls).containsExactly("interrupt:10:" + SESSION, "kick:" + CONNECTION);
    }

    // ---- 거부된 송출 차단 (ST-T049, ST-D042) ----

    @ParameterizedTest
    @EnumSource(MediaKickResult.class)
    void kickIsTriedOnceAndDoesNotChangeTheResult(MediaKickResult result) {
        transitions.confirm = BroadcastTransitionResult.REJECTED;
        kickResult = () -> result;

        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(calls).filteredOn(call -> call.startsWith("kick:")).hasSize(1);
    }

    @Test
    void kickExceptionDoesNotChangeTheResult() {
        transitions.confirm = BroadcastTransitionResult.REJECTED;
        kickResult = () -> {
            throw new IllegalStateException("boom");
        };

        assertThat(available()).isEqualTo(PublishSignalResult.HANDLED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusedPublishIsNotKickedUntilCompensationIsDone(boolean exception) {
        transitions.confirm = BroadcastTransitionResult.REJECTED;
        failInterrupt(exception);

        assertThat(available()).isEqualTo(PublishSignalResult.RETRY);
        assertThat(calls).noneMatch(call -> call.startsWith("kick:"));
    }

    @Test
    void confirmedOrDisconnectedPublishIsNotKicked() {
        available();
        unavailable();

        assertThat(calls).noneMatch(call -> call.startsWith("kick:"));
    }

    // ---- 끊김 신호 (ST-T008) ----

    @ParameterizedTest
    @CsvSource({"CONNECTING,FAILED", "ACTIVE,CLOSED", "STOPPING,CLOSED"})
    void unavailableEndsSessionThenInterrupts(StreamSessionStatus before, StreamSessionStatus after) {
        if (before != StreamSessionStatus.CONNECTING) {
            session.markActive(NOW);
        }
        if (before == StreamSessionStatus.STOPPING) {
            session.requestStop();
        }
        transitions.statusAtInterrupt = () -> assertThat(session.getStatus()).isEqualTo(after);
        assertThat(unavailable()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(session.getStatus()).isEqualTo(after);
        assertThat(sessions.flushes).isEqualTo(1);
        assertThat(calls).containsExactly("interrupt:10:" + SESSION);
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastTransitionResult.class, names = {"CONFLICT"}, mode = EnumSource.Mode.EXCLUDE)
    void settledInterruptResultIsHandled(BroadcastTransitionResult result) {
        transitions.interrupt = result;
        assertThat(unavailable()).isEqualTo(PublishSignalResult.HANDLED);
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void failedInterruptIsRetriedEvenThoughSessionEnded(boolean active, boolean exception) { // ST-T041
        if (active) {
            session.markActive(NOW);
        }
        failInterrupt(exception);
        assertThat(unavailable()).isEqualTo(PublishSignalResult.RETRY);
        assertThat(session.getStatus()).isEqualTo(active ? StreamSessionStatus.CLOSED : StreamSessionStatus.FAILED);

        healInterrupt();
        calls.clear();
        assertThat(unavailable()).isEqualTo(PublishSignalResult.HANDLED);
        assertThat(calls).containsExactly("interrupt:10:" + SESSION);
        assertThat(sessions.flushes).isEqualTo(1);
    }

    @Test
    void sessionSaveConflictOnUnavailableIsRetryWithoutInterrupt() {
        sessions.conflictOnce = true;
        assertThat(unavailable()).isEqualTo(PublishSignalResult.RETRY);
        assertThat(calls).isEmpty();
    }

    private void failInterrupt(boolean exception) {
        if (exception) {
            transitions.interruptError = new DataAccessResourceFailureException("down");
        } else {
            transitions.interrupt = BroadcastTransitionResult.CONFLICT;
        }
    }

    private void healInterrupt() {
        transitions.interruptError = null;
        transitions.interrupt = BroadcastTransitionResult.CHANGED;
    }

    private final class FakeTransitions implements BroadcastTransitionApi {
        BroadcastTransitionResult confirm = BroadcastTransitionResult.CHANGED;
        BroadcastTransitionResult interrupt = BroadcastTransitionResult.CHANGED;
        RuntimeException confirmError;
        RuntimeException interruptError;
        Runnable duringConfirm = () -> { };
        Runnable statusAtInterrupt = () -> { };

        @Override
        public BroadcastTransitionResult confirmPublish(long broadcastId, long memberId, UUID streamSessionId) {
            calls.add("confirm:" + broadcastId + ":" + memberId + ":" + streamSessionId);
            if (confirmError != null) {
                throw confirmError;
            }
            duringConfirm.run();
            return confirm;
        }

        @Override
        public BroadcastTransitionResult interrupt(long broadcastId, UUID streamSessionId) {
            statusAtInterrupt.run();
            calls.add("interrupt:" + broadcastId + ":" + streamSessionId);
            if (interruptError != null) {
                throw interruptError;
            }
            return interrupt;
        }

        @Override
        public BroadcastTransitionResult end(long broadcastId, long memberId) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeBroadcasts implements BroadcastQueryApi {
        BroadcastStatusView status = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.READY, null, PATH_ID);

        @Override
        public Optional<BroadcastStatusView> findStatus(long broadcastId) {
            return Optional.ofNullable(status);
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
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeSessions implements StreamSessionRepository {
        final Map<UUID, StreamSession> byId = new LinkedHashMap<>();
        int flushes;
        boolean failLookup;
        boolean conflictOnce;

        @Override
        public StreamSession save(StreamSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StreamSession saveAndFlush(StreamSession session) {
            if (conflictOnce) {
                conflictOnce = false;
                throw new StreamSessionConflictException(new RuntimeException("stale"));
            }
            flushes++;
            return session;
        }

        @Override
        public Optional<StreamSession> findById(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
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

        @Override
        public List<StreamSession> findByConnectionId(String connectionId) {
            if (failLookup) {
                throw new DataAccessResourceFailureException("down");
            }
            return byId.values().stream().filter(s -> connectionId.equals(s.getConnectionId())).toList();
        }
    }
}
