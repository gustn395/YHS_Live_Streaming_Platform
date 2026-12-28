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
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 방송 하나의 녹화(docs/recording/CONTEXT.md). 스키마의 원본은 {@code V20261227_5__recording_create_recordings.sql}이다.
 *
 * <p>중지 의도(이유·요청 시각·경계)와 실제 결과(적용·설정 제거·수집 완료)를 따로 가진다(RC-D026 (2)). 확정된 중지와 경계는 되돌리지
 * 않는다. 바꾸는 쪽은 항상 이 행을 잠근 트랜잭션에서 부른다. 시각은 DB 정밀도(마이크로초)로 자른다.
 */
@Entity
@Table(name = "recordings")
public class Recording extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "broadcast_id", nullable = false, updatable = false)
    private long broadcastId;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private long ownerId;

    @Column(name = "stream_path_id", length = 32, nullable = false, updatable = false)
    private String streamPathId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private RecordingStatus status;

    /** 처음 만들 때 정한 신규 허용 여부. 바뀌지 않는다(RC-D026 (4)). */
    @Column(name = "admitted", nullable = false, updatable = false)
    private boolean admitted;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", length = 30)
    private StopReason stopReason;

    @Column(name = "stop_requested_at")
    private Instant stopRequestedAt;

    /** 중지를 요청할 때의 누적 녹화 시간. 그 뒤 더 녹화된 양을 재는 기준이다(RC-D031 (5)). */
    @Column(name = "stop_requested_duration_ms")
    private Long stopRequestedDurationMs;

    @Column(name = "stop_requested_bytes")
    private Long stopRequestedBytes;

    @Column(name = "stop_applied_at")
    private Instant stopAppliedAt;

    @Column(name = "stop_config_removed_at")
    private Instant stopConfigRemovedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "boundary_state", length = 20, nullable = false)
    private BoundaryState boundaryState;

    @Column(name = "boundary_order")
    private Long boundaryOrder;

    /** 모든 파일이 마감되고 폴더에 빠진 파일이 없음을 확인한 시각. RC-BE-04의 시작 조건이다. */
    @Column(name = "ingest_finished_at")
    private Instant ingestFinishedAt;

    protected Recording() {
    }

    /** 허용된 녹화를 만든다. */
    public static Recording start(long broadcastId, long ownerId, String streamPathId) {
        return create(broadcastId, ownerId, streamPathId, true);
    }

    /**
     * 디스크 보호로 허용하지 않은 녹화를 만든다(RC-D030 (3)). 앞선 파일이 없음을 확인했으면 포함 대상이 없어 처음부터 녹화 불가이고(RC-D034
     * (4)), 폴더를 읽지 못했거나 제한 뒤에 시작했는지 가릴 수 없으면 경계 미확정이다(RC-D026 (6), RC-D035 (4)).
     *
     * @param boundary NONE 또는 UNDETERMINED
     */
    public static Recording rejected(long broadcastId, long ownerId, String streamPathId, StopReason reason,
                                     Boundary boundary, Instant now) {
        if (reason != StopReason.DISK_LOW && reason != StopReason.DISK_UNKNOWN) {
            throw new IllegalArgumentException("only disk protection can reject a new recording");
        }
        Recording recording = create(broadcastId, ownerId, streamPathId, false);
        recording.requestStop(reason, boundary, 0, 0, now);
        return recording;
    }

    private static Recording create(long broadcastId, long ownerId, String streamPathId, boolean admitted) {
        Recording recording = new Recording();
        recording.broadcastId = broadcastId;
        recording.ownerId = ownerId;
        recording.streamPathId = streamPathId;
        recording.admitted = admitted;
        recording.status = RecordingStatus.RECORDING;
        recording.boundaryState = BoundaryState.NOT_REQUESTED;
        return recording;
    }

    /** 중지 의도를 저장한다. 이미 요청했으면 처음 이유와 경계를 유지하고 false다. */
    public boolean requestStop(StopReason reason, Boundary boundary, long durationMs, long bytes, Instant now) {
        if (isStopRequested()) {
            return false;
        }
        stopReason = reason;
        stopRequestedAt = micros(now);
        stopRequestedDurationMs = durationMs;
        stopRequestedBytes = bytes;
        applyBoundary(boundary);
        return true;
    }

    /** 미확정 경계를 정한다. 미확정이 아니면 아무것도 바꾸지 않고 false다. 허용하지 않은 녹화에는 NONE만 줄 수 있다. */
    public boolean resolveBoundary(Boundary boundary) {
        if (boundaryState != BoundaryState.UNDETERMINED || boundary.state() == BoundaryState.UNDETERMINED) {
            return false;
        }
        applyBoundary(boundary);
        return true;
    }

    private void applyBoundary(Boundary boundary) {
        if (!admitted && boundary.state() == BoundaryState.DETERMINED) {
            throw new IllegalArgumentException("a rejected recording has no included file");
        }
        boundaryState = boundary.state();
        boundaryOrder = boundary.order();
        if (boundaryState == BoundaryState.NONE) {
            status = RecordingStatus.UNAVAILABLE;
        }
    }

    /** 경계를 정했으면 중지 뒤에 처음 등록된 파일은 이름의 시각과 관계없이 초과다(RC-D036 (3)). */
    public Inclusion inclusionOf(RecordingSegment segment) {
        return switch (boundaryState) {
            case NOT_REQUESTED -> Inclusion.INCLUDED;
            case NONE -> Inclusion.EXCESS;
            case UNDETERMINED -> Inclusion.UNKNOWN;
            case DETERMINED -> !segment.isRegisteredAfterStop() && segment.getStartOrder() <= boundaryOrder
                    ? Inclusion.INCLUDED : Inclusion.EXCESS;
        };
    }

    /** MediaMTX에 녹화 중지 설정이 있음을 처음 확인한 시각을 남긴다. */
    public void markStopApplied(Instant now) {
        requireStop();
        if (stopAppliedAt == null) {
            stopAppliedAt = micros(now);
        }
    }

    /** 중지 설정이 더는 없음을 처음 확인한 시각을 남긴다. 그 사이 수집이 다시 열렸으면 남기지 않아 중지를 계속 관리한다. */
    public void markStopConfigRemoved(Instant now) {
        requireStop();
        if (stopConfigRemovedAt == null && ingestFinishedAt != null) {
            stopConfigRemovedAt = micros(now);
        }
    }

    /** 수집을 끝낸다. 경계가 미확정이거나 이미 끝났으면 false다. */
    public boolean finishIngest(Instant now) {
        if (ingestFinishedAt != null || boundaryState == BoundaryState.UNDETERMINED) {
            return false;
        }
        ingestFinishedAt = micros(now);
        return true;
    }

    /** 끝낸 뒤 새 파일이나 바뀐 파일을 찾았을 때 수집을 다시 연다. 아직 쓰는 송출이 있을 수 있어 중지 설정도 다시 관리한다. */
    public boolean reopenIngest() {
        if (ingestFinishedAt == null) {
            return false;
        }
        ingestFinishedAt = null;
        stopConfigRemovedAt = null;
        return true;
    }

    private void requireStop() {
        if (!isStopRequested()) {
            throw new IllegalStateException("stop is not requested");
        }
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public boolean isStopRequested() {
        return stopRequestedAt != null;
    }

    public Long getId() {
        return id;
    }

    public long getBroadcastId() {
        return broadcastId;
    }

    public long getOwnerId() {
        return ownerId;
    }

    public String getStreamPathId() {
        return streamPathId;
    }

    public RecordingStatus getStatus() {
        return status;
    }

    public boolean isAdmitted() {
        return admitted;
    }

    public StopReason getStopReason() {
        return stopReason;
    }

    public Instant getStopRequestedAt() {
        return stopRequestedAt;
    }

    public Long getStopRequestedDurationMs() {
        return stopRequestedDurationMs;
    }

    public Long getStopRequestedBytes() {
        return stopRequestedBytes;
    }

    public Instant getStopAppliedAt() {
        return stopAppliedAt;
    }

    public Instant getStopConfigRemovedAt() {
        return stopConfigRemovedAt;
    }

    public BoundaryState getBoundaryState() {
        return boundaryState;
    }

    public Long getBoundaryOrder() {
        return boundaryOrder;
    }

    public Instant getIngestFinishedAt() {
        return ingestFinishedAt;
    }
}
