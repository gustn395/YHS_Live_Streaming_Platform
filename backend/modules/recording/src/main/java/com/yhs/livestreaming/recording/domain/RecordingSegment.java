package com.yhs.livestreaming.recording.domain;

import com.yhs.livestreaming.global.persistence.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 녹화 파일 하나(녹화 구간). 순서는 등록 순서가 아니라 파일 이름의 시작 시각이다(RC-D027). 마감 뒤에도 파일이 바뀌면 다시 연다
 * (RC-D033 (3)). 바꾸는 쪽은 녹화 행을 잠근 트랜잭션에서 부른다.
 */
@Entity
@Table(name = "recording_segments")
public class RecordingSegment extends BaseTimeEntity {

    /** 한 파일의 길이로 볼 수 있는 상한. 넘으면 시계 이상 등으로 보고 값을 쓰지 않는다. */
    private static final Duration MAX_DURATION = Duration.ofHours(24);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "recording_id", nullable = false, updatable = false)
    private long recordingId;

    @Column(name = "relative_path", nullable = false, updatable = false)
    private String relativePath;

    @Column(name = "start_order", nullable = false, updatable = false)
    private long startOrder;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    /** 중지 의도를 저장한 뒤에 DB에 처음 등록됐는지. 파일이 만들어진 때를 뜻하지 않으며 바뀌지 않는다(RC-D036 (1)). */
    @Column(name = "registered_after_stop", nullable = false, updatable = false)
    private boolean registeredAfterStop;

    /** 공개한 뒤에 DB에 처음 등록됐는지. 이런 파일은 후처리가 보지 않았으므로 지우지 않는다(RC-D054 (5)). 바뀌지 않는다. */
    @Column(name = "registered_after_publish", nullable = false, updatable = false)
    private boolean registeredAfterPublish;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "close_evidence", length = 20)
    private CloseEvidence closeEvidence;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Enumerated(EnumType.STRING)
    @Column(name = "duration_source", length = 20)
    private DurationSource durationSource;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "modified_at")
    private Instant modifiedAt;

    @Column(name = "excess_deleted_at")
    private Instant excessDeletedAt;

    /** 공개한 뒤 늦게 온 파일의 유실 판정을 마친 시각(RC-D062). 파일이 바뀌면 비운다. */
    @Column(name = "late_checked_at")
    private Instant lateCheckedAt;

    protected RecordingSegment() {
    }

    /**
     * @param registeredAfterStop    녹화 행을 잠근 채 본 중지 요청 여부
     * @param registeredAfterPublish 녹화 행을 잠근 채 본 공개 여부
     */
    public static RecordingSegment open(long recordingId, RecordingFile file, boolean registeredAfterStop,
                                        boolean registeredAfterPublish) {
        RecordingSegment segment = new RecordingSegment();
        segment.recordingId = recordingId;
        segment.relativePath = file.relativePath();
        segment.startOrder = file.startOrder();
        segment.startedAt = file.startedAt();
        segment.registeredAfterStop = registeredAfterStop;
        segment.registeredAfterPublish = registeredAfterPublish;
        return segment;
    }

    /**
     * 마감한다. 이미 마감됐으면 바꾸지 않고 false다. 다만 간접 증거로 마감한 구간에 완료 Hook이 늦게 오면 Hook 값으로 바꾼다.
     *
     * @param reported 완료 Hook이 보낸 길이. 없거나 비정상이면 수정 시각으로 추정하고, 추정도 비정상이면 길이를 비운다
     */
    public boolean close(CloseEvidence evidence, Duration reported, long sizeBytes, Instant modifiedAt, Instant now) {
        if (isClosed() && !(closeEvidence == CloseEvidence.INDIRECT && evidence == CloseEvidence.HOOK)) {
            return false;
        }
        if (!matches(sizeBytes, modifiedAt)) {
            lateCheckedAt = null;
        }
        closedAt = micros(now);
        closeEvidence = evidence;
        this.sizeBytes = sizeBytes;
        this.modifiedAt = micros(modifiedAt);
        if (evidence == CloseEvidence.HOOK && isPlausible(reported)) {
            durationMs = reported.toMillis();
            durationSource = DurationSource.HOOK;
        } else {
            durationMs = estimateMillis(startedAt, modifiedAt);
            durationSource = durationMs == null ? null : DurationSource.ESTIMATED;
        }
        return true;
    }

    /** 마감할 때와 파일이 다르면 마감을 취소하고 true다. 삭제한 구간은 다시 열지 않는다. */
    public boolean reopenIfChanged(long sizeBytes, Instant modifiedAt) {
        if (!isClosed() || excessDeletedAt != null || matches(sizeBytes, modifiedAt)) {
            return false;
        }
        closedAt = null;
        closeEvidence = null;
        durationMs = null;
        durationSource = null;
        this.sizeBytes = null;
        this.modifiedAt = null;
        lateCheckedAt = null;
        return true;
    }

    /** 마감할 때 기록한 크기·수정 시각과 같은지. */
    public boolean matches(long sizeBytes, Instant modifiedAt) {
        return isClosed() && this.sizeBytes == sizeBytes && this.modifiedAt.equals(micros(modifiedAt));
    }

    public void markExcessDeleted(Instant now) {
        if (!isClosed()) {
            throw new IllegalStateException("open segment cannot be deleted");
        }
        if (excessDeletedAt == null) {
            excessDeletedAt = micros(now);
        }
    }

    public void markLateChecked(Instant now) {
        lateCheckedAt = micros(now);
    }

    /** 수정 시각에서 시작 시각을 뺀 길이(ms). 음수이거나 상한을 넘으면 null이다(RC-D033 (4)). */
    public static Long estimateMillis(Instant startedAt, Instant modifiedAt) {
        Duration estimated = Duration.between(startedAt, modifiedAt);
        return isPlausible(estimated) ? estimated.toMillis() : null;
    }

    private static boolean isPlausible(Duration duration) {
        return duration != null && !duration.isNegative() && duration.compareTo(MAX_DURATION) <= 0;
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public boolean isClosed() {
        return closedAt != null;
    }

    public Long getId() {
        return id;
    }

    public long getRecordingId() {
        return recordingId;
    }

    public String getRelativePath() {
        return relativePath;
    }

    public long getStartOrder() {
        return startOrder;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public boolean isRegisteredAfterStop() {
        return registeredAfterStop;
    }

    public boolean isRegisteredAfterPublish() {
        return registeredAfterPublish;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public CloseEvidence getCloseEvidence() {
        return closeEvidence;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public DurationSource getDurationSource() {
        return durationSource;
    }

    public Long getSizeBytes() {
        return sizeBytes;
    }

    public Instant getModifiedAt() {
        return modifiedAt;
    }

    public Instant getLateCheckedAt() {
        return lateCheckedAt;
    }

    public Instant getExcessDeletedAt() {
        return excessDeletedAt;
    }
}
