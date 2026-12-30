package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.app.ReconcileRepository.Reason;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 대사 기록은 방송과 폴더마다 한 행이다(RC-T069·RC-T074). */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ReconcileRepositoryAdapter.class)
@Testcontainers
class ReconcileRepositoryPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-30T00:00:00Z");

    @Autowired
    private ReconcileRepositoryAdapter ledger;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE recordings, recording_reconciliations, recording_unmatched_folders CASCADE");
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT reason, attempts, first_failed_at = '2026-12-30T00:00:00Z' AS first_kept, "
                + "resolved_at IS NOT NULL AS resolved FROM recording_reconciliations");
    }

    @Test
    void countsAttemptsOfABroadcastInOneRowAndKeepsTheFirstTime() {
        ledger.recordMissing(10, Reason.UNREADABLE, T0);
        ledger.recordMissing(10, Reason.NO_FILE, T0.plusSeconds(600));
        assertThat(row()).containsEntry("reason", "NO_FILE").containsEntry("attempts", 2)
                .containsEntry("first_kept", true).containsEntry("resolved", false);
    }

    @Test
    void aRecordingResolvesItsBroadcastOnce() {
        ledger.recordMissing(10, Reason.NO_FILE, T0);
        ledger.recordMissing(11, Reason.NO_FILE, T0);
        assertThat(ledger.resolveRecorded(T0)).isZero();
        jdbc.update("INSERT INTO recordings (broadcast_id, owner_id, stream_path_id, status, admitted, boundary_state, "
                + "created_at, updated_at) VALUES (10, 20, ?, 'RECORDING', true, 'NOT_REQUESTED', now(), now())",
                "0".repeat(32));

        assertThat(ledger.resolveRecorded(T0.plusSeconds(1))).isEqualTo(1);
        assertThat(ledger.resolveRecorded(T0.plusSeconds(2))).isZero();
        assertThat(jdbc.queryForObject("SELECT broadcast_id FROM recording_reconciliations WHERE resolved_at IS NULL",
                Long.class)).isEqualTo(11);
    }

    @Test
    void keepsTheLatestSizeOfAnUnmatchedFolder() {
        String path = "9".repeat(32);
        ledger.recordUnmatched(path, 1, 10, T0);
        ledger.recordUnmatched(path, 2, 50, T0.plusSeconds(600));
        assertThat(jdbc.queryForMap("SELECT file_count, total_bytes, last_seen_at > first_seen_at AS later "
                + "FROM recording_unmatched_folders")).containsEntry("file_count", 2)
                .containsEntry("total_bytes", 50L).containsEntry("later", true);
    }
}
