package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.app.UploadRepository;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link UploadRepository}의 JPA 구현. */
@Repository
public class UploadRepositoryAdapter implements UploadRepository {

    private final UploadJpaRepository results;
    private final JdbcTemplate jdbc;

    public UploadRepositoryAdapter(UploadJpaRepository results, JdbcTemplate jdbc) {
        this.results = results;
        this.jdbc = jdbc;
    }

    @Override
    public List<UploadJob> findUploadable() {
        return results.findUploadable();
    }

    @Override
    public List<UploadJob> findUncleaned() {
        return results.findUncleaned();
    }

    @Override
    public Optional<RecordingResult> findResult(long recordingId) {
        return results.findById(recordingId);
    }

    @Override
    public List<UploadJob> findPublished() {
        return results.findPublished();
    }

    @Override
    public List<RecordingResult> findMissingObjects() {
        return results.findByObjectMissingAtIsNotNull();
    }

    @Override
    public void recordObject(String objectKey, long recordingId, Instant now) {
        jdbc.update("""
                INSERT INTO recording_objects (object_key, recording_id, created_at) VALUES (?, ?, ?)
                ON CONFLICT (object_key) DO UPDATE SET created_at = EXCLUDED.created_at, deleted_at = NULL""",
                objectKey, recordingId, Timestamp.from(now));
    }

    @Override
    public boolean isUnusedObject(String objectKey, Instant recordedBefore) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM recording_objects o
                    JOIN recordings r ON r.id = o.recording_id
                    JOIN recording_results s ON s.recording_id = r.id AND s.process_token = r.process_token
                    WHERE o.object_key = ? AND o.created_at <= ? AND r.status = 'PUBLISHED'
                        AND s.object_key IS NOT NULL AND s.object_key <> o.object_key
                        AND o.object_key LIKE ? || r.stream_path_id || '/%')""", Boolean.class, objectKey,
                Timestamp.from(recordedBefore), UploadJob.KEY_PREFIX));
    }

    @Override
    public boolean isPurgedObject(String objectKey) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM recording_objects o JOIN recordings r ON r.id = o.recording_id
                    WHERE o.object_key = ? AND r.purged_at IS NOT NULL
                        AND o.object_key LIKE ? || r.stream_path_id || '/%')""", Boolean.class, objectKey,
                UploadJob.KEY_PREFIX));
    }

    @Override
    public void markObjectDeleted(String objectKey, Instant now) {
        jdbc.update("UPDATE recording_objects SET deleted_at = ? WHERE object_key = ?", Timestamp.from(now), objectKey);
    }

    /**
     * 녹화당 결과가 하나이고 한 상태에만 있으므로, 대기에서 공개나 보류로 바뀌어도 두 번 세거나 빠지지 않는다. 공개를 내렸거나 지운 결과도 객체가
     * 남아 있는 동안은 센다. 장부는 지금 결과의 객체 이름({@link UploadJob#objectKeyOf})과 같은 행만 본다. 공개했던 결과는 장부가 없으면
     * 지운 것을 확인하지 못한 것이므로 세고, 공개 전에 지운 결과는 장부에 있을 때만 센다.
     */
    @Override
    public long sumStoredBytes() {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(s.size_bytes), 0) FROM recordings r
                JOIN recording_results s ON s.recording_id = r.id AND s.process_token = r.process_token
                LEFT JOIN recording_objects o ON o.object_key = coalesce(s.object_key,
                    ? || r.stream_path_id || '/' || s.process_token || '.mp4')
                WHERE r.status = 'PROCESSED'
                    OR s.object_key IS NOT NULL AND o.deleted_at IS NULL
                    OR r.deleted_at IS NOT NULL AND o.object_key IS NOT NULL AND o.deleted_at IS NULL""", Long.class,
                UploadJob.KEY_PREFIX);
    }
}
