package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.global.persistence.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 후처리 결과(RC-D043). 녹화당 하나다. 무효가 된 뒤에도 파일을 정리할 수 있게 남으므로, 쓰는 쪽은 녹화 상태가 {@code PROCESSED}나
 * {@code PUBLISHED}이고 작업 토큰이 녹화의 것과 같은지 함께 확인한다.
 */
@Entity
@Table(name = "recording_results")
public class RecordingResult extends BaseTimeEntity {

    @Id
    @Column(name = "recording_id")
    private Long recordingId;

    @Column(name = "process_token", nullable = false, length = 36)
    private String processToken;

    @Column(name = "input_duration_ms", nullable = false)
    private long inputDurationMs;

    @Column(name = "input_bytes", nullable = false)
    private long inputBytes;

    @Column(name = "has_audio", nullable = false)
    private boolean hasAudio;

    @Column(name = "audio_observed", nullable = false)
    private boolean audioObserved;

    @Column(name = "video_interval_ms", nullable = false)
    private long videoIntervalMs;

    @Column(name = "short_audio_loss_ms", nullable = false)
    private long shortAudioLossMs;

    @Column(name = "over_reached_at")
    private Instant overReachedAt;

    @Column(name = "over_estimated", nullable = false)
    private boolean overEstimated;

    @Column(name = "over_ms", nullable = false)
    private long overMs;

    @Column(name = "over_bytes", nullable = false)
    private long overBytes;

    @Enumerated(EnumType.STRING)
    @Column(name = "over_cause", nullable = false, length = 20)
    private Overrun.Cause overCause;

    @Column(name = "relative_path")
    private String relativePath;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "duration_ms")
    private Long durationMs;

    /** 후처리 검증 직후 결과 파일의 해시(RC-D052 (4)). 이전 버전의 Backend가 만든 결과에는 없다. */
    @Column(name = "sha256", length = 64)
    private String sha256;

    @Column(name = "file_modified_at")
    private Instant fileModifiedAt;

    @Column(name = "object_key")
    private String objectKey;

    @Column(name = "object_etag", length = 64)
    private String objectEtag;

    /** 로컬 파일을 지울 권한을 얻은 시각(RC-D068). 비우지 않는다. */
    @Column(name = "local_cleaning_started_at")
    private Instant localCleaningStartedAt;

    @Column(name = "local_cleaned_at")
    private Instant localCleanedAt;

    /** 공개한 객체가 Storage에 없음을 확인한 시각(RC-D064 (4)). 다시 보이면 비운다. */
    @Column(name = "object_missing_at")
    private Instant objectMissingAt;

    /**
     * 결과 파일.
     *
     * @param sha256     검증을 통과한 직후의 해시
     * @param modifiedAt 그때의 수정 시각
     */
    public record ResultFile(String relativePath, long sizeBytes, long durationMs, String sha256, Instant modifiedAt) {
    }

    /**
     * 입력에서 잰 값.
     *
     * @param inputDurationMs 병합 대상의 실제 길이의 합
     * @param audioObserved   음성 유무를 송출 관찰로도 확인했는지(RC-D047 (5))
     * @param videoIntervalMs 공백으로 세지 않은 0.5초 초과 영상 간격의 합
     * @param shortAudioLossMs 0.5초 이하인 음성 공백의 합. 공백 행에는 없지만 누적 판정에 들어간다
     * @param overrun         방송당 한도를 넘긴 양(RC-D044)
     */
    public record Measures(long inputDurationMs, long inputBytes, boolean hasAudio, boolean audioObserved,
                           long videoIntervalMs, long shortAudioLossMs, Overrun overrun) {
    }

    protected RecordingResult() {
    }

    /** 결과 파일이 없는 결과. 보류한 녹화는 이대로 남는다. */
    public static RecordingResult of(long recordingId, String processToken, Measures measures) {
        RecordingResult result = new RecordingResult();
        result.recordingId = recordingId;
        result.processToken = processToken;
        result.inputDurationMs = measures.inputDurationMs();
        result.inputBytes = measures.inputBytes();
        result.hasAudio = measures.hasAudio();
        result.audioObserved = measures.audioObserved();
        result.videoIntervalMs = measures.videoIntervalMs();
        result.shortAudioLossMs = measures.shortAudioLossMs();
        result.overReachedAt = measures.overrun().reachedAt();
        result.overEstimated = measures.overrun().estimated();
        result.overMs = measures.overrun().overMs();
        result.overBytes = measures.overrun().overBytes();
        result.overCause = measures.overrun().cause();
        return result;
    }

    public RecordingResult withFile(ResultFile file) {
        RecordingResult result = of(recordingId, processToken, getMeasures());
        result.relativePath = file.relativePath();
        result.sizeBytes = file.sizeBytes();
        result.durationMs = file.durationMs();
        result.sha256 = file.sha256();
        result.fileModifiedAt = file.modifiedAt() == null ? null : file.modifiedAt().truncatedTo(ChronoUnit.MICROS);
        return result;
    }

    /** 확인한 객체를 남긴다. */
    public void storedAs(String objectKey, String objectEtag) {
        this.objectKey = objectKey;
        this.objectEtag = objectEtag;
    }

    /** 처음 얻은 시각을 남긴다. */
    public void startLocalCleaning(Instant now) {
        localCleaningStartedAt = localCleaningStartedAt == null ? now.truncatedTo(ChronoUnit.MICROS)
                : localCleaningStartedAt;
    }

    public boolean isLocalCleaningStarted() {
        return localCleaningStartedAt != null;
    }

    public void markLocalCleaned(Instant now) {
        localCleanedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    /** 처음 확인한 시각을 남긴다. */
    public void markObjectMissing(Instant now) {
        objectMissingAt = objectMissingAt == null ? now.truncatedTo(ChronoUnit.MICROS) : objectMissingAt;
    }

    public void objectFound() {
        objectMissingAt = null;
    }

    public Long getRecordingId() {
        return recordingId;
    }

    public String getProcessToken() {
        return processToken;
    }

    public Measures getMeasures() {
        return new Measures(inputDurationMs, inputBytes, hasAudio, audioObserved, videoIntervalMs, shortAudioLossMs,
                new Overrun(overReachedAt, overEstimated, overMs, overBytes, overCause));
    }

    public String getRelativePath() {
        return relativePath;
    }

    public Long getSizeBytes() {
        return sizeBytes;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public String getSha256() {
        return sha256;
    }

    public Instant getFileModifiedAt() {
        return fileModifiedAt;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public String getObjectEtag() {
        return objectEtag;
    }

    public Instant getObjectMissingAt() {
        return objectMissingAt;
    }

    public Instant getLocalCleanedAt() {
        return localCleanedAt;
    }
}
