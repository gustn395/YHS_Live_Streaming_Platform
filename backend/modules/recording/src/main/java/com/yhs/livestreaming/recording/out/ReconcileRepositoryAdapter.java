package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.ReconcileRepository;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link ReconcileRepository}의 구현. 한 문장으로 넣거나 고친다. */
@Repository
public class ReconcileRepositoryAdapter implements ReconcileRepository {

    private final JdbcTemplate jdbc;

    public ReconcileRepositoryAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void recordMissing(long broadcastId, Reason reason, Instant now) {
        Timestamp at = Timestamp.from(now);
        jdbc.update("""
                INSERT INTO recording_reconciliations AS r
                    (broadcast_id, reason, attempts, first_failed_at, last_checked_at)
                VALUES (?, ?, 1, ?, ?)
                ON CONFLICT (broadcast_id) DO UPDATE SET reason = EXCLUDED.reason, attempts = r.attempts + 1,
                    last_checked_at = EXCLUDED.last_checked_at, resolved_at = NULL""", broadcastId, reason.name(), at, at);
    }

    @Override
    public int resolveRecorded(Instant now) {
        return jdbc.update("""
                UPDATE recording_reconciliations m SET resolved_at = ?
                WHERE m.resolved_at IS NULL
                    AND EXISTS (SELECT 1 FROM recordings r WHERE r.broadcast_id = m.broadcast_id)""",
                Timestamp.from(now));
    }

    @Override
    public void recordUnmatched(String streamPathId, int files, long bytes, Instant now) {
        Timestamp at = Timestamp.from(now);
        jdbc.update("""
                INSERT INTO recording_unmatched_folders
                    (stream_path_id, file_count, total_bytes, first_seen_at, last_seen_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (stream_path_id) DO UPDATE SET file_count = EXCLUDED.file_count,
                    total_bytes = EXCLUDED.total_bytes, last_seen_at = EXCLUDED.last_seen_at""",
                streamPathId, files, bytes, at, at);
    }
}
