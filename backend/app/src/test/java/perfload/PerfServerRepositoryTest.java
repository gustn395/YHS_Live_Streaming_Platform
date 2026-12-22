package perfload;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.streaming.app.StreamSessionRepository;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 측정 서버 {@code repo} 명령(RF-F49). 서버 없이 가짜 저장소로 호출 방식만 확인한다. */
class PerfServerRepositoryTest {

    private static final String HASH = "a".repeat(64);

    @Test
    void 대사_연결_조회_누적은_송출_중_연결마다_한_번씩_조회한다() {
        List<StreamSession> valid = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            valid.add(session(i, true));
        }
        valid.add(session(1_000, false)); // CONNECTING은 송출 목록에 없다고 보고 빼낸다
        FakeSessions sessions = new FakeSessions(valid);

        String reply = PerfServerMain.repository(sessions, "conn-cycle");

        assertThat(reply).contains("rows=150").contains("pages=150");
        assertThat(sessions.connectionLookups).hasSize(150).doesNotHaveDuplicates();
        assertThat(sessions.connectedPages).isEqualTo(2); // 목록 수집은 대사처럼 100건씩 넘긴다
    }

    private static StreamSession session(int n, boolean active) {
        StreamSession session = StreamSession.prepare(new UUID(0, n + 1), n + 1, 1, HASH, Instant.now().plusSeconds(3600));
        session.markConnecting(new UUID(1, n + 1).toString());
        if (active) {
            session.markActive(Instant.now());
        }
        return session;
    }

    private static final class FakeSessions implements StreamSessionRepository {

        private final List<StreamSession> valid;
        private final List<String> connectionLookups = new ArrayList<>();
        private int connectedPages;

        FakeSessions(List<StreamSession> valid) {
            this.valid = valid.stream().sorted(Comparator.comparing(StreamSession::getId)).toList();
        }

        @Override
        public List<StreamSession> findConnectedAfter(UUID after, int limit) {
            connectedPages++;
            return valid.stream().filter(s -> s.getId().compareTo(after) > 0).limit(limit).toList();
        }

        @Override
        public List<StreamSession> findByConnectionId(String connectionId) {
            connectionLookups.add(connectionId);
            return valid.stream().filter(s -> connectionId.equals(s.getConnectionId())).toList();
        }

        @Override
        public StreamSession save(StreamSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StreamSession saveAndFlush(StreamSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findById(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<StreamSession> findByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findByCredentialHash(String credentialHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<StreamSession> findExpiredPreparingAfter(Instant now, UUID after, int limit) {
            throw new UnsupportedOperationException();
        }
    }
}
