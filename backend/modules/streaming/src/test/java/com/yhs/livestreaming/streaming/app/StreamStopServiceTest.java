package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 명시적 종료(ST-D036~ST-D038): ST-T019·ST-T020(종료·재요청), ST-T045(차단 실패), ST-T046(경쟁·재확인 제한). 저장소 대역은 커밋된
 * 값만 다시 읽히고, 실패한 트랜잭션의 변경은 버린다. 실제 커밋 경쟁은 PostgreSQL 통합 테스트가 본다.
 */
class StreamStopServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;

    private final Deque<BroadcastTransitionResult> endResults = new ArrayDeque<>();
    private int endCalls;
    private final Store store = new Store();
    private final Media media = new Media();

    private StoppedStream stop() {
        return new StreamStopService(new Transitions(), store, media, Clock.fixed(NOW, ZoneOffset.UTC), store.tx)
                .stop(BROADCAST, OWNER);
    }

    // ---- 종료 명령의 결과 (ST-D036) ----

    @ParameterizedTest
    @CsvSource({"REJECTED,STREAM_NOT_STOPPABLE,1", "NOT_FOUND,BROADCAST_NOT_FOUND,1", "NOT_OWNER,AUTH_ACCESS_DENIED,1",
            "CONFLICT,STREAM_SESSION_CONFLICT,2"})
    void refusedEndChangesNothing(BroadcastTransitionResult result, String code, int calls) {
        endResults.add(result);
        endResults.add(result);
        UUID session = store.add(StreamSessionStatus.ACTIVE);

        BusinessException refused = catchThrowableOfType(BusinessException.class, this::stop);

        assertThat(refused.errorCode().code()).isEqualTo(code);
        assertThat(endCalls).isEqualTo(calls);
        assertThat(media.kicked).isEmpty();
        assertThat(store.status(session)).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    /** 종료 명령이 주지 않는 결과는 거부로 바꾸지 않는다(계약 위반). */
    @ParameterizedTest
    @EnumSource(value = BroadcastTransitionResult.class, names = {"STALE_IGNORED", "MEMBER_INACTIVE"})
    void unexpectedEndResultIsNotReportedAsRefusal(BroadcastTransitionResult result) {
        endResults.add(result);
        store.add(StreamSessionStatus.ACTIVE);

        assertThatThrownBy(this::stop).isInstanceOf(IllegalStateException.class);
        assertThat(media.kicked).isEmpty();
    }

    @Test
    void endConflictIsRetriedOnce() {
        endResults.add(BroadcastTransitionResult.CONFLICT);
        endResults.add(BroadcastTransitionResult.CHANGED);

        assertThat(stop()).isEqualTo(new StoppedStream(BROADCAST, BroadcastState.ENDED, true));
        assertThat(endCalls).isEqualTo(2);
    }

    @Test
    void alreadyEndedBroadcastStillStopsRemainingConnection() {
        endResults.add(BroadcastTransitionResult.ALREADY_APPLIED);
        UUID session = store.add(StreamSessionStatus.FAILED);

        assertThat(stop()).isEqualTo(new StoppedStream(BROADCAST, BroadcastState.ENDED, true));
        assertThat(media.kicked).containsExactly(store.connection(session));
    }

    // ---- 끊을 대상과 세션 상태 (ST-D037) ----

    @ParameterizedTest
    @CsvSource({"CONNECTING,CONNECTING,CLOSED", "ACTIVE,STOPPING,CLOSED", "STOPPING,STOPPING,CLOSED",
            "CLOSED,CLOSED,CLOSED", "FAILED,FAILED,FAILED"})
    void connectedSessionIsKickedAndOnlyValidOneIsClosed(StreamSessionStatus before, StreamSessionStatus atKick,
                                                         StreamSessionStatus after) {
        UUID session = store.add(before);
        List<StreamSessionStatus> seen = new ArrayList<>();
        media.duringKick = () -> seen.add(store.status(session));

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(seen).containsExactly(atKick);
        assertThat(media.kicked).containsExactly(store.connection(session));
        assertThat(store.status(session)).isEqualTo(after);
    }

    @Test
    void preparingSessionIsClosedWithoutKick() {
        UUID session = store.add(StreamSessionStatus.PREPARING);

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(store.status(session)).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(media.kicked).isEmpty();
    }

    @Test
    void validSessionIsKickedBeforeEndedOnes() {
        UUID newest = store.add(StreamSessionStatus.CLOSED);
        UUID valid = store.add(StreamSessionStatus.ACTIVE);
        UUID oldest = store.add(StreamSessionStatus.FAILED);

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(media.kicked).containsExactly(store.connection(valid), store.connection(newest),
                store.connection(oldest));
    }

    @Test
    void malformedConnectionIdIsNotConfirmed() {
        store.add(StreamSessionStatus.ACTIVE, "not-a-uuid");

        assertThat(stop().mediaStopped()).isFalse();
        assertThat(media.kicked).isEmpty();
    }

    // ---- 차단 실패 (ST-D038) ----

    @ParameterizedTest
    @CsvSource({"CONNECTING,CONNECTING", "ACTIVE,STOPPING", "STOPPING,STOPPING", "CLOSED,CLOSED", "FAILED,FAILED"})
    void unconfirmedKickKeepsSessionState(StreamSessionStatus before, StreamSessionStatus after) {
        UUID session = store.add(before);
        media.results.add(MediaKickResult.FAILED);

        assertThat(stop()).isEqualTo(new StoppedStream(BROADCAST, BroadcastState.ENDED, false));

        assertThat(media.kicked).hasSize(1);
        assertThat(store.status(session)).isEqualTo(after);
    }

    @ParameterizedTest
    @EnumSource(value = MediaKickResult.class, names = {"STOPPED", "RETRYABLE", "FAILED"})
    void retryableKickIsRetriedOnce(MediaKickResult second) {
        store.add(StreamSessionStatus.ACTIVE);
        media.results.add(MediaKickResult.RETRYABLE);
        media.results.add(second);

        assertThat(stop().mediaStopped()).isEqualTo(second == MediaKickResult.STOPPED);
        assertThat(media.kicked).hasSize(2);
    }

    @Test
    void unconfirmedKickStopsFollowingTargets() {
        UUID valid = store.add(StreamSessionStatus.ACTIVE);
        store.add(StreamSessionStatus.CLOSED);
        media.results.add(MediaKickResult.FAILED);

        assertThat(stop().mediaStopped()).isFalse();
        assertThat(media.kicked).containsExactly(store.connection(valid));
    }

    @Test
    void kickExceptionKeepsEndedResult() {
        store.add(StreamSessionStatus.ACTIVE);
        media.duringKick = () -> {
            throw new IllegalStateException("unexpected");
        };

        assertThat(stop()).isEqualTo(new StoppedStream(BROADCAST, BroadcastState.ENDED, false));
    }

    // ---- 경쟁 (ST-T046) ----

    @ParameterizedTest
    @CsvSource({"CONNECTING,FAILED,FAILED", "ACTIVE,CLOSED,CLOSED", "CONNECTING,ACTIVE,CLOSED"})
    void signalDuringKickIsNotOverwritten(StreamSessionStatus before, StreamSessionStatus bySignal,
                                          StreamSessionStatus after) {
        UUID session = store.add(before);
        int[] flushesAtKick = new int[1];
        media.duringKick = () -> {
            store.set(session, bySignal);
            flushesAtKick[0] = store.flushes;
        };

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(store.status(session)).isEqualTo(after);
        assertThat(store.flushes - flushesAtKick[0]).isEqualTo(bySignal == StreamSessionStatus.ACTIVE ? 1 : 0);
    }

    /** 인증이 먼저 커밋돼 PREPARING 닫기가 충돌하면 다시 읽어 CONNECTING을 끊는다. 충돌은 flush·commit 어느 쪽에서도 난다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lateConnectingIsKickedAfterConflict(boolean atCommit) {
        UUID session = store.add(StreamSessionStatus.PREPARING);
        String connection = UUID.randomUUID().toString();
        store.failNext(atCommit, conflict(atCommit), () -> store.connect(session, connection));

        assertThat(stop().mediaStopped()).isTrue();

        assertThat(media.kicked).containsExactly(UUID.fromString(connection));
        assertThat(store.status(session)).isEqualTo(StreamSessionStatus.CLOSED);
    }

    @ParameterizedTest
    @CsvSource({"true,2,true,3", "false,2,true,3", "true,3,false,3", "false,3,false,3"})
    void preparingConflictIsTriedAtMostThreeTimes(boolean atCommit, int conflicts, boolean stopped, int attempts) {
        UUID session = store.add(StreamSessionStatus.PREPARING);
        for (int i = 0; i < conflicts; i++) {
            store.failNext(atCommit, conflict(atCommit), () -> { });
        }

        assertThat(stop().mediaStopped()).isEqualTo(stopped);

        assertThat(store.tx.executions).isEqualTo(attempts);
        assertThat(store.status(session))
                .isEqualTo(stopped ? StreamSessionStatus.CLOSED : StreamSessionStatus.PREPARING);
    }

    @ParameterizedTest
    @CsvSource({"true,2,true", "false,2,true", "true,3,false", "false,3,false"})
    void closingConflictIsTriedAtMostThreeTimes(boolean atCommit, int conflicts, boolean stopped) {
        UUID session = store.add(StreamSessionStatus.STOPPING); // 첫 트랜잭션은 바꿀 것이 없다
        media.duringKick = () -> {
            for (int i = 0; i < conflicts; i++) {
                store.failNext(atCommit, conflict(atCommit), () -> { });
            }
        };

        assertThat(stop().mediaStopped()).isEqualTo(stopped);

        assertThat(store.tx.executions).isEqualTo(1 + 3);
        assertThat(media.kicked).hasSize(1);
        assertThat(store.status(session))
                .isEqualTo(stopped ? StreamSessionStatus.CLOSED : StreamSessionStatus.STOPPING);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void otherDatabaseErrorIsNotRetried(boolean duringKick) {
        store.add(duringKick ? StreamSessionStatus.STOPPING : StreamSessionStatus.PREPARING);
        Runnable fail = () -> store.failNext(false, new DataAccessResourceFailureException("down"), () -> { });
        if (duringKick) {
            media.duringKick = fail;
        } else {
            fail.run();
        }

        assertThat(stop()).isEqualTo(new StoppedStream(BROADCAST, BroadcastState.ENDED, false));
        assertThat(store.tx.executions).isEqualTo(duringKick ? 2 : 1);
    }

    /** 연결은 끊겼는데 CLOSED 저장이 실패하면, 재요청이 다시 끊고 세션 정리를 마친다. */
    @Test
    void requestAgainClosesSessionWhoseClosingFailed() {
        UUID session = store.add(StreamSessionStatus.ACTIVE);
        media.duringKick = () -> store.failNext(false, new DataAccessResourceFailureException("down"), () -> { });
        assertThat(stop().mediaStopped()).isFalse();
        assertThat(store.status(session)).isEqualTo(StreamSessionStatus.STOPPING);

        media.duringKick = () -> { };
        endResults.add(BroadcastTransitionResult.ALREADY_APPLIED);

        assertThat(stop().mediaStopped()).isTrue();
        assertThat(store.status(session)).isEqualTo(StreamSessionStatus.CLOSED);
    }

    private static RuntimeException conflict(boolean atCommit) {
        return atCommit ? new OptimisticLockingFailureException("stale")
                : new StreamSessionConflictException(new RuntimeException("stale"));
    }

    private final class Transitions implements BroadcastTransitionApi {
        @Override
        public BroadcastTransitionResult end(long broadcastId, long memberId) {
            assertThat(broadcastId).isEqualTo(BROADCAST);
            assertThat(memberId).isEqualTo(OWNER);
            endCalls++;
            return endResults.isEmpty() ? BroadcastTransitionResult.CHANGED : endResults.poll();
        }

        @Override
        public BroadcastTransitionResult confirmPublish(long broadcastId, long memberId, UUID streamSessionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public BroadcastTransitionResult interrupt(long broadcastId, UUID streamSessionId) {
            throw new UnsupportedOperationException();
        }
    }

    private final class Media implements MediaSessionKicker {
        final List<UUID> kicked = new ArrayList<>();
        final Deque<MediaKickResult> results = new ArrayDeque<>();
        Runnable duringKick = () -> { };

        @Override
        public MediaKickResult kick(UUID connectionId) {
            assertThat(store.tx.active).as("연결 종료는 트랜잭션 밖").isFalse();
            assertThat(endCalls).as("ENDED 커밋이 먼저").isPositive();
            kicked.add(connectionId);
            duringKick.run();
            return results.isEmpty() ? MediaKickResult.STOPPED : results.poll();
        }
    }

    private record Row(StreamSessionStatus status, String connectionId) {
    }

    private record Failure(boolean atCommit, RuntimeException error, Runnable winner) {
    }

    /** 커밋된 값만 읽히는 저장소 대역. */
    private static final class Store implements StreamSessionRepository {
        final Map<UUID, Row> rows = new LinkedHashMap<>();
        final Map<UUID, Row> pending = new LinkedHashMap<>();
        final Deque<Failure> failures = new ArrayDeque<>();
        final Tx tx = new Tx();
        int flushes;

        UUID add(StreamSessionStatus status) {
            return add(status, status == StreamSessionStatus.PREPARING ? null : UUID.randomUUID().toString());
        }

        UUID add(StreamSessionStatus status, String connectionId) {
            UUID id = UUID.randomUUID();
            rows.put(id, new Row(status, connectionId));
            return id;
        }

        void set(UUID id, StreamSessionStatus status) {
            rows.put(id, new Row(status, rows.get(id).connectionId()));
        }

        void connect(UUID id, String connectionId) {
            rows.put(id, new Row(StreamSessionStatus.CONNECTING, connectionId));
        }

        StreamSessionStatus status(UUID id) {
            return rows.get(id).status();
        }

        UUID connection(UUID id) {
            return UUID.fromString(rows.get(id).connectionId());
        }

        /** 다음 저장(flush) 또는 그 트랜잭션의 commit이 실패하고, 그때 다른 쪽(winner)의 변경이 보인다. */
        void failNext(boolean atCommit, RuntimeException error, Runnable winner) {
            failures.add(new Failure(atCommit, error, winner));
        }

        private void failIfPlanned(boolean atCommit) {
            Failure next = failures.peek();
            if (next != null && next.atCommit() == atCommit) {
                failures.poll();
                next.winner().run();
                throw next.error();
            }
        }

        private static StreamSession entity(UUID id, Row row) {
            StreamSession session = StreamSession.prepare(id, BROADCAST, OWNER, "a".repeat(64), NOW.plusSeconds(300));
            if (row.connectionId() != null) {
                session.markConnecting(row.connectionId());
            }
            switch (row.status()) {
                case PREPARING, CONNECTING -> { }
                case ACTIVE -> session.markActive(NOW.minusSeconds(60));
                case STOPPING -> {
                    session.markActive(NOW.minusSeconds(60));
                    session.requestStop();
                }
                case CLOSED -> session.close(NOW.minusSeconds(30));
                case FAILED -> session.fail(NOW.minusSeconds(30));
            }
            return session;
        }

        @Override
        public List<StreamSession> findByBroadcastId(long broadcastId) {
            assertThat(broadcastId).isEqualTo(BROADCAST);
            return rows.entrySet().stream().map(e -> entity(e.getKey(), e.getValue())).toList();
        }

        @Override
        public Optional<StreamSession> findById(UUID id) {
            return Optional.ofNullable(rows.get(id)).map(row -> entity(id, row));
        }

        @Override
        public StreamSession saveAndFlush(StreamSession session) {
            failIfPlanned(false);
            flushes++;
            pending.put(session.getId(), new Row(session.getStatus(), session.getConnectionId()));
            return session;
        }

        @Override
        public StreamSession save(StreamSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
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
            throw new UnsupportedOperationException();
        }

        final class Tx implements TransactionOperations {
            int executions;
            boolean active;

            @Override
            public <T> T execute(TransactionCallback<T> action) {
                executions++;
                active = true;
                pending.clear();
                try {
                    T result = action.doInTransaction(new SimpleTransactionStatus());
                    failIfPlanned(true);
                    rows.putAll(pending);
                    return result;
                } finally {
                    active = false;
                }
            }
        }
    }
}
