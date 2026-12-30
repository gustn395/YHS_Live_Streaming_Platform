package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.PurgeRepository;
import com.yhs.livestreaming.recording.app.PurgeTarget;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link PurgeRepository}의 JDBC 구현. 부르는 쪽의 JPA 트랜잭션과 같은 연결을 쓴다. */
@Repository
public class PurgeRepositoryAdapter implements PurgeRepository {

    /** 조건은 {@code Recording.isPurgeable}과 같다. 여기서 고른 뒤 잠그고 다시 확인한다. */
    private static final String TARGETS = """
            SELECT id, stream_path_id FROM recordings r
            WHERE purged_at IS NULL AND (deleted_at IS NOT NULL OR broadcast_ended_at <= ?)
                AND ingest_finished_at IS NOT NULL AND status <> 'PROCESSING'
                AND (stop_requested_at IS NULL OR stop_config_removed_at IS NOT NULL)
                AND (%1$s IS NULL OR %1$s <= ?) AND (%2$s)
            ORDER BY coalesce(%1$s, deleted_at, broadcast_ended_at), id""";
    private static final String LOCAL_TARGETS = TARGETS.formatted("local_purge_next_at", "local_purged_at IS NULL");
    /** 로컬 정리를 기다리지 않는다. 로컬 파일이 남았는데 지울 객체가 없으면 할 일이 없으므로 뺀다. */
    private static final String OBJECT_TARGETS = TARGETS.formatted("object_purge_next_at", """
            local_purged_at IS NOT NULL
                OR EXISTS (SELECT 1 FROM recording_objects o WHERE o.recording_id = r.id AND o.deleted_at IS NULL)
                OR EXISTS (SELECT 1 FROM recording_results t WHERE t.recording_id = r.id AND t.object_key IS NOT NULL
                    AND NOT EXISTS (SELECT 1 FROM recording_objects o WHERE o.object_key = t.object_key))""");
    /** 타임라인이 구간을 가리키므로 구간이 마지막이다. */
    private static final List<String> DETAILS = List.of("recording_timeline", "recording_gaps",
            "recording_observations", "recording_results", "recording_segments");

    private final JdbcTemplate jdbc;

    public PurgeRepositoryAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<PurgeTarget> findLocalTargets(Instant now, Instant expiredBefore) {
        return find(LOCAL_TARGETS, now, expiredBefore);
    }

    @Override
    public List<PurgeTarget> findObjectTargets(Instant now, Instant expiredBefore) {
        return find(OBJECT_TARGETS, now, expiredBefore);
    }

    private List<PurgeTarget> find(String sql, Instant now, Instant expiredBefore) {
        return jdbc.query(sql, (row, index) -> new PurgeTarget(row.getLong(1), row.getString(2)),
                Timestamp.from(expiredBefore), Timestamp.from(now));
    }

    @Override
    public void adoptObject(String objectKey, long recordingId, Instant now) {
        jdbc.update("""
                INSERT INTO recording_objects (object_key, recording_id, created_at) VALUES (?, ?, ?)
                ON CONFLICT (object_key) DO NOTHING""", objectKey, recordingId, Timestamp.from(now));
    }

    @Override
    public Set<String> findRemainingObjects(long recordingId) {
        return new TreeSet<>(jdbc.queryForList("SELECT object_key FROM recording_objects WHERE recording_id = ? "
                + "AND deleted_at IS NULL", String.class, recordingId));
    }

    @Override
    public void deleteDetails(long recordingId) {
        DETAILS.forEach(table -> jdbc.update("DELETE FROM " + table + " WHERE recording_id = ?", recordingId));
    }

    @Override
    public List<Unpurged> findUnpurged(long afterId, int limit) {
        return jdbc.query("""
                SELECT id, broadcast_id, broadcast_ended_at FROM recordings
                WHERE deleted_at IS NULL AND purged_at IS NULL AND id > ? ORDER BY id LIMIT ?""",
                PurgeRepositoryAdapter::unpurged, afterId, limit);
    }

    private static Unpurged unpurged(ResultSet row, int index) throws SQLException {
        Timestamp endedAt = row.getTimestamp(3);
        return new Unpurged(row.getLong(1), row.getLong(2), endedAt == null ? null : endedAt.toInstant());
    }
}
