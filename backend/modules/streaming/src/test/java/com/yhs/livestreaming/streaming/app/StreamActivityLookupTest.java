package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.ActiveStreamStatus;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * ST-T025 (1)·(2)·(3): 대사 포트의 DB 사전 판정과 MediaMTX 결과 변환(ST-D015). 끝난 세션·식별자 없음은 MediaMTX를 부르지 않는다.
 */
class StreamActivityLookupTest {

    private static final long BROADCAST_ID = 10L;
    private static final UUID SESSION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String CONNECTION_ID = "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b";
    private static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");

    private final FakeRepository repository = new FakeRepository();
    private final FakeReader reader = new FakeReader();
    private final StreamActivityLookup lookup = new StreamActivityLookup(repository, reader);

    @Test
    void missingSessionIsInactiveWithoutMediaServerCall() {
        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.INACTIVE);
        assertThat(reader.calls).isEmpty();
    }

    @Test
    void sessionOfOtherBroadcastIsInactiveWithoutMediaServerCall() {
        repository.put(session(BROADCAST_ID + 1, s -> {
            s.markConnecting(CONNECTION_ID);
            s.markActive(T0);
        }));

        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.INACTIVE);
        assertThat(reader.calls).isEmpty();
    }

    @Test
    void preparingSessionIsInactiveWithoutMediaServerCall() {
        repository.put(session(BROADCAST_ID, s -> { }));

        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.INACTIVE);
        assertThat(reader.calls).isEmpty();
    }

    @Test
    void closedSessionIsInactiveWithoutMediaServerCall() {
        repository.put(session(BROADCAST_ID, s -> {
            s.markConnecting(CONNECTION_ID);
            s.markActive(T0);
            s.close(T0.plusSeconds(5));
        }));

        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.INACTIVE);
        assertThat(reader.calls).isEmpty();
    }

    @Test
    void closedByPreparingReplacementIsInactive() {
        repository.put(session(BROADCAST_ID, s -> s.close(T0)));

        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.INACTIVE);
        assertThat(reader.calls).isEmpty();
    }

    @Test
    void failedSessionIsInactiveWithoutMediaServerCall() {
        repository.put(session(BROADCAST_ID, s -> {
            s.markConnecting(CONNECTION_ID);
            s.fail(T0);
        }));

        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.INACTIVE);
        assertThat(reader.calls).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(PublishSessionState.class)
    void connectingActiveAndStoppingAreDecidedByMediaServer(PublishSessionState state) {
        ActiveStreamStatus expected = switch (state) {
            case PUBLISHING -> ActiveStreamStatus.ACTIVE;
            case ABSENT -> ActiveStreamStatus.INACTIVE;
            case UNKNOWN, UNAVAILABLE -> ActiveStreamStatus.UNAVAILABLE;
        };
        reader.result = state;
        List<Consumer<StreamSession>> setups = List.of(
                s -> s.markConnecting(CONNECTION_ID),
                s -> {
                    s.markConnecting(CONNECTION_ID);
                    s.markActive(T0);
                },
                s -> {
                    s.markConnecting(CONNECTION_ID);
                    s.markActive(T0);
                    s.requestStop();
                });

        for (Consumer<StreamSession> setup : setups) {
            repository.put(session(BROADCAST_ID, setup));
            assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(expected);
        }
        assertThat(reader.calls).containsOnly(UUID.fromString(CONNECTION_ID)).hasSize(3);
    }

    @Test
    void connectionIdThatIsNotUuidIsUnavailableWithoutMediaServerCall() {
        repository.put(session(BROADCAST_ID, s -> {
            s.markConnecting("not-a-uuid");
            s.markActive(T0);
        }));

        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.UNAVAILABLE);
        assertThat(reader.calls).isEmpty();
    }

    @Test
    void databaseFailureIsUnavailable() {
        repository.failure = new DataAccessResourceFailureException("db down");

        assertThat(lookup.findActiveStream(BROADCAST_ID, SESSION_ID)).isEqualTo(ActiveStreamStatus.UNAVAILABLE);
        assertThat(reader.calls).isEmpty();
    }

    @Test
    void lookupDoesNotChangeSession() {
        StreamSession active = session(BROADCAST_ID, s -> {
            s.markConnecting(CONNECTION_ID);
            s.markActive(T0);
        });
        repository.put(active);
        reader.result = PublishSessionState.ABSENT;

        lookup.findActiveStream(BROADCAST_ID, SESSION_ID);

        assertThat(repository.writes).isZero();
        assertThat(active.getStatus()).isEqualTo(com.yhs.livestreaming.streaming.domain.StreamSessionStatus.ACTIVE);
    }

    private static StreamSession session(long broadcastId, Consumer<StreamSession> setup) {
        StreamSession session = StreamSession.prepare(SESSION_ID, broadcastId, 1L, "a".repeat(64), T0.plusSeconds(300));
        setup.accept(session);
        return session;
    }

    private static final class FakeReader implements MediaSessionReader {
        private final List<UUID> calls = new ArrayList<>();
        private PublishSessionState result = PublishSessionState.PUBLISHING;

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
            calls.add(connectionId);
            return result;
        }
    }

    private static final class FakeRepository implements StreamSessionRepository {
        private final Map<UUID, StreamSession> sessions = new HashMap<>();
        private RuntimeException failure;
        private int writes;

        void put(StreamSession session) {
            sessions.put(session.getId(), session);
        }

        @Override
        public StreamSession save(StreamSession session) {
            writes++;
            return session;
        }

        @Override
        public StreamSession saveAndFlush(StreamSession session) {
            writes++;
            return session;
        }

        @Override
        public Optional<StreamSession> findById(UUID id) {
            if (failure != null) {
                throw failure;
            }
            return Optional.ofNullable(sessions.get(id));
        }

        @Override
        public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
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
}
