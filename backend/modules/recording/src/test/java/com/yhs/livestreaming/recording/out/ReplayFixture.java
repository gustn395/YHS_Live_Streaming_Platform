package com.yhs.livestreaming.recording.out;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;

/** 공개까지 끝난 녹화를 DB에 바로 넣는다. 스키마 제약은 그대로 적용된다. */
final class ReplayFixture {

    private final JdbcTemplate jdbc;

    ReplayFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    static String token(long broadcastId) {
        return "00000000-0000-0000-0000-%012d".formatted(broadcastId);
    }

    static String objectKey(long broadcastId) {
        return "recordings/%032d/%s.mp4".formatted(broadcastId, token(broadcastId));
    }

    /** @param endedAt null이면 이전 버전이 공개한 행이다 */
    long published(long broadcastId, long ownerId, Instant endedAt, boolean partial) {
        long id = jdbc.queryForObject("""
                INSERT INTO recordings (broadcast_id, owner_id, stream_path_id, status, admitted, stop_reason,
                    stop_requested_at, stop_requested_duration_ms, stop_requested_bytes, stop_applied_at,
                    stop_config_removed_at, boundary_state, boundary_order, ingest_finished_at, process_token,
                    process_started_at, published_at, broadcast_ended_at, created_at, updated_at)
                SELECT ?, ?, ?, 'PUBLISHED', true, CASE WHEN p THEN 'DURATION_LIMIT' END, CASE WHEN p THEN now() END,
                    CASE WHEN p THEN 1 END, CASE WHEN p THEN 1 END, CASE WHEN p THEN now() END,
                    CASE WHEN p THEN now() END, CASE WHEN p THEN 'DETERMINED' ELSE 'NOT_REQUESTED' END,
                    CASE WHEN p THEN 1 END, now(), ?, now(), now(), ?, now(), now()
                FROM (SELECT ?::boolean AS p) x RETURNING id""", Long.class, broadcastId, ownerId,
                "%032d".formatted(broadcastId), token(broadcastId),
                endedAt == null ? null : Timestamp.from(endedAt), partial);
        jdbc.update("""
                INSERT INTO recording_results (recording_id, process_token, input_duration_ms, input_bytes, has_audio,
                    audio_observed, video_interval_ms, short_audio_loss_ms, over_estimated, over_ms, over_bytes,
                    over_cause, relative_path, size_bytes, duration_ms, sha256, file_modified_at, object_key,
                    object_etag, created_at, updated_at)
                VALUES (?, ?, 2000, 200, true, false, 0, 0, false, 0, 0, 'NONE', ?, 190, 2000, ?, now(), ?, 'e', now(),
                    now())""", id, token(broadcastId),
                "processed/%032d/%s.mp4".formatted(broadcastId, token(broadcastId)), "a".repeat(64),
                objectKey(broadcastId));
        return id;
    }

    void timeline(long recordingId, int sequence, long startMs, long endMs, Instant startedAt) {
        String pathId = jdbc.queryForObject("SELECT stream_path_id FROM recordings WHERE id = ?", String.class,
                recordingId);
        long segment = jdbc.queryForObject("""
                INSERT INTO recording_segments (recording_id, relative_path, start_order, started_at,
                    registered_after_stop, created_at, updated_at)
                VALUES (?, ?, ?, ?, false, now(), now()) RETURNING id""", Long.class, recordingId,
                "live/%s/%d_Z.mp4".formatted(pathId, sequence), sequence + 1, Timestamp.from(startedAt));
        jdbc.update("INSERT INTO recording_timeline (recording_id, sequence, segment_id, video_start_ms, video_end_ms, "
                + "started_at) VALUES (?, ?, ?, ?, ?, ?)", recordingId, sequence, segment, startMs, endMs,
                Timestamp.from(startedAt));
    }
}
