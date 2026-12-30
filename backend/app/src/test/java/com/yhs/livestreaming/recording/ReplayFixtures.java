package com.yhs.livestreaming.recording;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.jdbc.core.JdbcTemplate;

/** 회원·방송·녹화를 DB에 바로 넣는다. 스키마 제약은 그대로 적용된다. */
final class ReplayFixtures {

    static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    private final JdbcTemplate jdbc;

    ReplayFixtures(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void clean() {
        jdbc.execute("TRUNCATE recordings, recording_segments, recording_results, recording_timeline, broadcasts, "
                + "members CASCADE");
    }

    long member(String nickname, String status) {
        String username = "u" + jdbc.queryForObject("SELECT count(*) FROM members", Integer.class);
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "?, now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname, status);
    }

    static String pathId(long broadcastId) {
        return "%032d".formatted(broadcastId);
    }

    static String token(long broadcastId) {
        return "00000000-0000-0000-0000-%012d".formatted(broadcastId);
    }

    /** 끝난 방송. 한 시간 동안 했다. */
    long broadcast(long ownerId, String title, Instant endedAt) {
        long id = jdbc.queryForObject("SELECT nextval(pg_get_serial_sequence('broadcasts', 'id'))", Long.class);
        jdbc.update("""
                INSERT INTO broadcasts (id, owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    ended_at, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ENDED', gen_random_uuid(), ?, ?, 0, now(), now())""", id, ownerId, title, pathId(id),
                Timestamp.from(endedAt.minusSeconds(3600)), Timestamp.from(endedAt));
        return id;
    }

    void deleteBroadcast(long broadcastId) {
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", broadcastId);
    }

    /** 공개 전 상태의 녹화. {@code columns}는 SET 절에 그대로 들어간다. */
    long recording(long broadcastId, long ownerId, String columns) {
        long id = jdbc.queryForObject("INSERT INTO recordings (broadcast_id, owner_id, stream_path_id, status, admitted, "
                + "boundary_state, created_at, updated_at) VALUES (?, ?, ?, 'RECORDING', true, 'NOT_REQUESTED', now(), "
                + "now()) RETURNING id", Long.class, broadcastId, ownerId, pathId(broadcastId));
        if (!columns.isEmpty()) {
            jdbc.update("UPDATE recordings SET " + columns + " WHERE id = ?", id);
        }
        return id;
    }

    static String processed(String status) {
        return "status = '" + status + "', ingest_finished_at = now(), process_token = 't', process_started_at = now()";
    }

    /** @param endedAt null이면 이전 버전이 공개한 행이다 */
    long published(long broadcastId, long ownerId, Instant endedAt) {
        long id = recording(broadcastId, ownerId, "status = 'PUBLISHED', ingest_finished_at = now(), process_token = '"
                + token(broadcastId) + "', process_started_at = now(), published_at = now(), broadcast_ended_at = "
                + (endedAt == null ? "NULL" : "'" + endedAt + "'"));
        jdbc.update("""
                INSERT INTO recording_results (recording_id, process_token, input_duration_ms, input_bytes, has_audio,
                    audio_observed, video_interval_ms, short_audio_loss_ms, over_estimated, over_ms, over_bytes,
                    over_cause, relative_path, size_bytes, duration_ms, sha256, file_modified_at, object_key,
                    object_etag, created_at, updated_at)
                VALUES (?, ?, 2000, 200, true, false, 0, 0, false, 0, 0, 'NONE', ?, 190, 2000, ?, now(), ?, 'e', now(),
                    now())""", id, token(broadcastId),
                "processed/%s/%s.mp4".formatted(pathId(broadcastId), token(broadcastId)), "a".repeat(64),
                "recordings/%s/%s.mp4".formatted(pathId(broadcastId), token(broadcastId)));
        return id;
    }

    void markPartial(long recordingId) {
        jdbc.update("UPDATE recordings SET stop_reason = 'SIZE_LIMIT', stop_requested_at = now(), "
                + "stop_requested_duration_ms = 1, stop_requested_bytes = 1, stop_applied_at = now(), "
                + "stop_config_removed_at = now(), boundary_state = 'DETERMINED', boundary_order = 1 WHERE id = ?",
                recordingId);
    }

    void timeline(long recordingId, int sequence, long startMs, long endMs, Instant startedAt) {
        String pathId = jdbc.queryForObject("SELECT stream_path_id FROM recordings WHERE id = ?", String.class,
                recordingId);
        long segment = jdbc.queryForObject("INSERT INTO recording_segments (recording_id, relative_path, start_order, "
                + "started_at, registered_after_stop, created_at, updated_at) VALUES (?, ?, ?, ?, false, now(), now()) "
                + "RETURNING id", Long.class, recordingId, "live/%s/%d_Z.mp4".formatted(pathId, sequence), sequence + 1,
                Timestamp.from(startedAt));
        jdbc.update("INSERT INTO recording_timeline (recording_id, sequence, segment_id, video_start_ms, video_end_ms, "
                + "started_at) VALUES (?, ?, ?, ?, ?, ?)", recordingId, sequence, segment, startMs, endMs,
                Timestamp.from(startedAt));
    }
}
