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
import java.util.List;
import java.util.UUID;

/**
 * 방송 하나의 녹화(docs/recording/CONTEXT.md). 스키마의 원본은 {@code V20261227_5}부터의
 * recording 마이그레이션이다.
 *
 * <p>중지 의도(이유·요청 시각·경계)와 실제 결과(적용·설정 제거·수집 완료)를 따로 가진다(RC-D026 (2)). 확정된 중지와 경계는 되돌리지
 * 않는다. 바꾸는 쪽은 항상 이 행을 잠근 트랜잭션에서 부른다. 시각은 DB 정밀도(마이크로초)로 자른다.
 */
@Entity
@Table(name = "recordings")
public class Recording extends BaseTimeEntity {

    /** 실패하거나 고착된 뒤 다시 할 때까지의 간격. 다 쓰면 다시 하지 않는다(RC-D059 (2)). */
    private static final List<Duration> RETRY_WAITS =
            List.of(Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(6));

    /** 물리 정리는 위의 간격을 다 쓴 뒤에도 하루 한 번씩 계속한다(RC-D072). */
    private static final Duration LAST_PURGE_WAIT = Duration.ofDays(1);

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

    /** 지금 후처리하는 작업. 결과 파일 이름에도 들어가 어느 작업의 파일인지 가린다. 확정한 뒤에도 남는다. */
    @Column(name = "process_token", length = 36)
    private String processToken;

    @Column(name = "process_started_at")
    private Instant processStartedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "hold_reason", length = 20)
    private HoldReason holdReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "failed_stage", length = 20)
    private ProcessStage failedStage;

    @Column(name = "failed_elapsed_ms")
    private Long failedElapsedMs;

    /** 확정한 결과가 쓸 수 없게 된 시각. 입력이 다시 마감돼 처리를 시작하거나 보류로 끝나면 비운다(RC-D060). */
    @Column(name = "result_invalidated_at")
    private Instant resultInvalidatedAt;

    /** 공개한 시각이자 처리가 끝난 시각. 공개를 내려도 남는다. */
    @Column(name = "published_at")
    private Instant publishedAt;

    /** 실패와 고착을 합친 횟수. 입력이 바뀌면 새로 센다(RC-D059). */
    @Column(name = "failure_count", nullable = false)
    private int failureCount;

    /** FAILED일 때만 뜻이 있다. */
    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    /** 증명하지 못한 채 끝낸 경계인지. 그러면 중지 뒤에 등록된 파일을 초과로 보지 않고 남긴다(RC-D061). */
    @Column(name = "boundary_forced", nullable = false)
    private boolean boundaryForced;

    /** 영상을 검사하지 않고 수집 단계에서 정한 보류 사유. */
    @Enumerated(EnumType.STRING)
    @Column(name = "ingest_hold", length = 20)
    private HoldReason ingestHold;

    /** 폴더를 정상으로 읽고 원본이 없음을 이어서 확인한 시간의 합(RC-D066 (4)). */
    @Column(name = "source_missing_ms", nullable = false)
    private long sourceMissingMs;

    /** 공개를 내린 시각(RC-D062). */
    @Column(name = "withdrawn_at")
    private Instant withdrawnAt;

    /** 방송이 끝난 시각이자 만료의 기준(RC-D081). 이전 버전이 공개한 녹화는 채우기 전까지 비어 있다. */
    @Column(name = "broadcast_ended_at")
    private Instant broadcastEndedAt;

    /** 소유자가 지웠거나 방송이 삭제된 시각(RC-D069·RC-D070). 되돌리지 않는다. */
    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** 물리 정리에 이어서 실패한 횟수와 다시 할 시각(RC-D072). */
    @Column(name = "local_purge_failure_count", nullable = false)
    private int localPurgeFailureCount;

    @Column(name = "local_purge_next_at")
    private Instant localPurgeNextAt;

    @Column(name = "object_purge_failure_count", nullable = false)
    private int objectPurgeFailureCount;

    @Column(name = "object_purge_next_at")
    private Instant objectPurgeNextAt;

    /** 로컬 파일을 모두 지운 시각. 늦은 파일이 나타나면 비운다. */
    @Column(name = "local_purged_at")
    private Instant localPurgedAt;

    /** 객체까지 지운 것을 확인하고 하위 자료를 지운 시각(RC-D073). */
    @Column(name = "purged_at")
    private Instant purgedAt;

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
        if (reason != StopReason.DISK_LOW && reason != StopReason.DISK_UNKNOWN
                && reason != StopReason.STORAGE_LIMIT) {
            throw new IllegalArgumentException("only disk or storage protection can reject a new recording");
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

    /**
     * 끝내 증명하지 못한 경계를 정한다(RC-D061, RC-D066 (1)). 중지 전에 등록된 파일까지만 넣고, 그 밖의 파일은 초과로 보지 않는다. 미확정이
     * 아니면 아무것도 바꾸지 않고 false다.
     */
    public boolean forceBoundary(Boundary boundary) {
        if (!resolveBoundary(boundary)) {
            return false;
        }
        boundaryForced = true;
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

    /**
     * 경계를 정했으면 중지 뒤에 처음 등록된 파일은 이름의 시각과 관계없이 초과다(RC-D036 (3)). 강제로 정한 경계면 초과라고 증명하지 못한
     * 것이므로 모름이다.
     */
    public Inclusion inclusionOf(RecordingSegment segment) {
        return switch (boundaryState) {
            case NOT_REQUESTED -> Inclusion.INCLUDED;
            case NONE -> boundaryForced ? Inclusion.UNKNOWN : Inclusion.EXCESS;
            case UNDETERMINED -> Inclusion.UNKNOWN;
            case DETERMINED -> !segment.isRegisteredAfterStop() && segment.getStartOrder() <= boundaryOrder
                    ? Inclusion.INCLUDED : boundaryForced ? Inclusion.UNKNOWN : Inclusion.EXCESS;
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
            settleIngestHold(now);
            settleDeleted(now);
        }
    }

    /** 수집을 끝낸다. 경계가 미확정이거나 이미 끝났으면 false다. */
    public boolean finishIngest(Instant now) {
        if (ingestFinishedAt != null || boundaryState == BoundaryState.UNDETERMINED) {
            return false;
        }
        ingestFinishedAt = micros(now);
        sourceMissingMs = 0;
        settleDeleted(now);
        return true;
    }

    /**
     * 병합할 수 없는 채로 수집을 끝낸다. 상태는 중지 설정까지 정리한 뒤에 WITHHELD가 된다. 주기 검사 대상에 새 사유가 있으면 이전 버전의
     * Backend가 목록을 읽지 못해 모든 녹화의 보호가 멈추기 때문이다.
     *
     * @param reason 확실한 파일이 없으면 BOUNDARY_UNKNOWN, 원본이 사라졌으면 LOST
     * @param token  결과를 만든 작업이 없으므로 새로 정한 값
     */
    public boolean finishIngestHeld(HoldReason reason, String token, Instant now) {
        boolean undetermined = boundaryState == BoundaryState.UNDETERMINED;
        if (ingestFinishedAt != null || undetermined != (reason == HoldReason.BOUNDARY_UNKNOWN)) {
            return false;
        }
        boundaryForced |= undetermined;
        ingestFinishedAt = micros(now);
        sourceMissingMs = 0;
        ingestHold = reason;
        processToken = token;
        if (!isStopRequested()) {
            settleIngestHold(now);
        }
        return true;
    }

    private void settleIngestHold(Instant now) {
        if (ingestHold != null && status == RecordingStatus.RECORDING) {
            status = RecordingStatus.WITHHELD;
            holdReason = ingestHold;
            processStartedAt = micros(now);
            resultInvalidatedAt = null;
        }
    }

    /** 원본이 없음을 이어서 확인한 시간을 더하고 합을 돌려준다. */
    public long addSourceMissing(Duration confirmed) {
        sourceMissingMs += confirmed.toMillis();
        return sourceMissingMs;
    }

    public void sourcesFound() {
        sourceMissingMs = 0;
    }

    /** 원본이 사라져 보류했는지. 영상을 검사해 유실로 판정한 것과 다르다. */
    public boolean isWaitingForSources() {
        return !isDeleted() && status == RecordingStatus.WITHHELD && ingestHold == HoldReason.LOST;
    }

    /**
     * 끝낸 뒤 결과에 영향을 주는 새 파일이나 바뀐 파일을 찾았을 때 수집을 다시 연다. 아직 쓰는 송출이 있을 수 있어 중지 설정도 다시
     * 관리한다. 후처리 중이면 그 작업의 소유권을 거두고, 이미 확정한 결과면 무효로 만든다.
     * 공개했거나 지운 녹화는 바꾸지 않는다. 원본을 지운 뒤에는 다시 병합할 수 없어, 공개를 내리면 영상을 되살릴 수 없다(RC-D054 (5)).
     *
     * @param inputChanged 병합 대상이 바뀌었는지. 그때만 실패 횟수를 새로 센다(RC-D059 (3))
     */
    public boolean reopenIngest(boolean inputChanged, Instant now) {
        if (hasBeenPublished() || isDeleted()) {
            return false;
        }
        // 이미 열려 있어도 입력이 바뀐 것은 같다. 원본이 달라 돌려보낸 녹화({@link #awaitSources})가 그렇다
        if (inputChanged) {
            failureCount = 0;
            nextRetryAt = null;
        }
        if (ingestFinishedAt == null) {
            return false;
        }
        ingestFinishedAt = null;
        stopConfigRemovedAt = null;
        if (isSettled()) {
            resultInvalidatedAt = micros(now);
        }
        if (isSettled() || status == RecordingStatus.PROCESSING || ingestHold != null) {
            clearProcessing();
        }
        ingestHold = null;
        return true;
    }

    // ---- 후처리(RC-D043·RC-D045). 토큰이 다른 작업은 아무것도 바꾸지 못한다 ----

    /**
     * 후처리를 시작한다. 실패한 녹화는 재시도할 때가 됐을 때만이고, 공개한 적이 있으면 시작하지 않는다. 중지 설정까지 정리된 녹화만 시작한다.
     * 주기 검사가 읽는 녹화({@code findOpen})에는 새 상태가 없어야 이전 버전의 Backend로 되돌려도 다른 녹화의 보호가 이어진다.
     */
    public boolean startProcessing(String token, Instant now) {
        if (hasBeenPublished() || isDeleted() || isOpen()
                || status != RecordingStatus.RECORDING && !isRetryDue(now)) {
            return false;
        }
        clearProcessing();
        resultInvalidatedAt = null;
        ingestHold = null;
        status = RecordingStatus.PROCESSING;
        processToken = token;
        processStartedAt = micros(now);
        return true;
    }

    /** 이전 버전이 남긴 실패에는 횟수가 없다. 한 번도 다시 하지 않은 것이라 바로 한다. */
    private boolean isRetryDue(Instant now) {
        return status == RecordingStatus.FAILED
                && (failureCount == 0 || nextRetryAt != null && !now.isBefore(nextRetryAt));
    }

    public boolean isProcessedBy(String token) {
        return status == RecordingStatus.PROCESSING && processToken.equals(token);
    }

    public boolean completeProcessing(String token) {
        return settle(token, RecordingStatus.PROCESSED);
    }

    public boolean withhold(String token, HoldReason reason) {
        if (!settle(token, RecordingStatus.WITHHELD)) {
            return false;
        }
        holdReason = reason;
        return true;
    }

    public boolean failProcessing(String token, ProcessStage stage, long elapsedMs, Instant now) {
        if (!isProcessedBy(token)) {
            return false;
        }
        fail(stage, elapsedMs, now);
        return true;
    }

    /** 주인이 없는 작업을 실패로 거둔다(RC-D059 (1)). 처리 중인 작업이 없음을 아는 쪽만 부른다. */
    public boolean recoverInterrupted(String token, Instant now) {
        return isProcessedBy(token) && failProcessing(token, ProcessStage.INTERRUPTED,
                Math.max(0, Duration.between(processStartedAt, now).toMillis()), now);
    }

    private void fail(ProcessStage stage, long elapsedMs, Instant now) {
        status = RecordingStatus.FAILED;
        failedStage = stage;
        failedElapsedMs = elapsedMs;
        nextRetryAt = failureCount < RETRY_WAITS.size() ? micros(now.plus(RETRY_WAITS.get(failureCount))) : null;
        failureCount++;
    }

    /**
     * 처리하려는 원본이 없거나 달라 수집부터 다시 확인한다. 입력이 바뀐 것인지는 수집이 정하므로 실패 횟수는 그대로 둔다. 원본이 계속 없으면
     * 수집이 24시간을 세어 보류한다(RC-D060 (2)).
     */
    public boolean awaitSources(String token) {
        if (!isProcessedBy(token)) {
            return false;
        }
        clearProcessing();
        ingestFinishedAt = null;
        stopConfigRemovedAt = null;
        return true;
    }

    /** 결과 없이 놓는다. 공간 부족, 취소, 종료처럼 실패가 아닌 경우다. */
    public boolean releaseProcessing(String token) {
        if (!isProcessedBy(token)) {
            return false;
        }
        clearProcessing();
        return true;
    }

    private boolean settle(String token, RecordingStatus result) {
        if (!isProcessedBy(token)) {
            return false;
        }
        status = result;
        return true;
    }

    // ---- 공개(RC-D051) ----

    public boolean isPublishable(String token) {
        return status == RecordingStatus.PROCESSED && processToken.equals(token);
    }

    /** 업로드를 확인한 결과를 공개하고 만료의 기준이 되는 방송 종료 시각을 함께 남긴다. */
    public boolean publish(String token, Instant broadcastEndedAt, Instant now) {
        if (!isPublishable(token)) {
            return false;
        }
        status = RecordingStatus.PUBLISHED;
        publishedAt = micros(now);
        this.broadcastEndedAt = broadcastEndedAt == null ? null : micros(broadcastEndedAt);
        return true;
    }

    /** 다시 시도해도 올릴 수 없는 결과를 실패로 남긴다(RC-D053 (3)). 재시도는 원본을 다시 병합한다. */
    public boolean failUpload(String token, long elapsedMs, Instant now) {
        if (!isPublishable(token)) {
            return false;
        }
        fail(ProcessStage.UPLOAD, elapsedMs, now);
        return true;
    }

    public boolean isPublished() {
        return status == RecordingStatus.PUBLISHED;
    }

    /**
     * 늦은 파일로 유실이 확인된 공개를 보류로 바꾼다(RC-D062). 원본을 이미 지웠으므로 다시 처리하지 않고, 결과와 객체는 그대로 가리킨다.
     */
    public boolean withdraw(String token, Instant now) {
        if (!isPublished() || !processToken.equals(token)) {
            return false;
        }
        status = RecordingStatus.WITHHELD;
        holdReason = HoldReason.LOST;
        withdrawnAt = micros(now);
        return true;
    }

    /** 공개한 적이 있는지. 원본을 지웠을 수 있어 다시 병합하지 않는다. */
    public boolean hasBeenPublished() {
        return publishedAt != null;
    }

    private void clearProcessing() {
        status = RecordingStatus.RECORDING;
        processToken = null;
        processStartedAt = null;
        holdReason = null;
        failedStage = null;
        failedElapsedMs = null;
    }

    private boolean isSettled() {
        return status == RecordingStatus.PROCESSED || status == RecordingStatus.WITHHELD
                || status == RecordingStatus.FAILED;
    }

    /** 주기 검사가 맡은 녹화인지: 수집이 끝나지 않았거나 중지 설정이 남았다. 조건은 저장소의 {@code findOpen}과 같다. */
    public boolean isOpen() {
        return ingestFinishedAt == null || isStopRequested() && stopConfigRemovedAt == null;
    }

    /** 후처리를 시작했거나 끝냈는지. 그 뒤에 온 초과 파일은 결과를 바꾸지 않는다. */
    public boolean isPostprocessed() {
        return isSettled() || status == RecordingStatus.PROCESSING || isPublished();
    }

    // ---- 삭제와 물리 정리(RC-D069~RC-D076) ----

    /**
     * 지운 것으로 표시한다. 수집이 끝난 녹화는 이전 버전의 Backend도 처리하거나 공개하지 않는 WITHHELD로 바꾸고, 끝나지 않았으면 끝날 때 바꾼다.
     * 공개한 적이 없는 녹화에 공개 이력을 만들지 않고, 삭제를 보류 이유로 적지 않는다.
     *
     * @return 이미 지웠으면 false
     */
    public boolean delete(Instant now) {
        if (isDeleted()) {
            return false;
        }
        deletedAt = micros(now);
        if (isPublished()) {
            withdrawnAt = deletedAt;
        }
        settleDeleted(now);
        return true;
    }

    private void settleDeleted(Instant now) {
        if (!isDeleted() || isOpen() || status == RecordingStatus.WITHHELD || status == RecordingStatus.UNAVAILABLE) {
            return;
        }
        if (status == RecordingStatus.RECORDING || status == RecordingStatus.PROCESSING) {
            processToken = UUID.randomUUID().toString(); // 진행 중인 병합이 자기 결과가 저장됐다고 보지 않게 한다
            processStartedAt = micros(now);
        }
        status = RecordingStatus.WITHHELD;
        failedStage = null;
        failedElapsedMs = null;
        nextRetryAt = null;
        resultInvalidatedAt = null;
    }

    /**
     * 지운 녹화의 수집을 끝낸다. 병합하지 않으므로 경계를 증명하거나 없어진 원본을 기다리지 않는다. 송출이 끝난 것을 확인한 뒤에만 부른다.
     *
     * @return 지우지 않았거나 이미 끝났으면 false
     */
    public boolean finishDeletedIngest(Instant now) {
        if (!isDeleted() || ingestFinishedAt != null) {
            return false;
        }
        forceBoundary(Boundary.none());
        return finishIngest(now);
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    /** 파일과 객체를 지워도 되는 상태인지. 지웠거나 만료됐는지는 부르는 쪽이 본다. */
    public boolean isPurgeable() {
        return purgedAt == null && !isOpen() && status != RecordingStatus.PROCESSING;
    }

    /** 로컬 파일을 모두 지웠음을 남긴다. */
    public boolean markLocalPurged(Instant now) {
        if (!isPurgeable() || localPurgedAt != null) {
            return false;
        }
        localPurgedAt = micros(now);
        localPurgeFailureCount = 0;
        localPurgeNextAt = null;
        return true;
    }

    /** 객체까지 없는 것을 확인했음을 남긴다. */
    public boolean markPurged(Instant now) {
        if (!isPurgeable() || localPurgedAt == null) {
            return false;
        }
        purgedAt = micros(now);
        objectPurgeFailureCount = 0;
        objectPurgeNextAt = null;
        return true;
    }

    /** 로컬 파일을 지우지 못했다. 끝까지 다시 한다(RC-D072). 객체의 정리는 늦추지 않는다. */
    public void localPurgeFailed(Instant now) {
        localPurgeNextAt = nextPurge(localPurgeFailureCount++, now);
    }

    /** 객체를 지우지 못했다. 끝까지 다시 한다(RC-D072). 로컬 파일의 정리는 늦추지 않는다. */
    public void objectPurgeFailed(Instant now) {
        objectPurgeNextAt = nextPurge(objectPurgeFailureCount++, now);
    }

    private static Instant nextPurge(int failures, Instant now) {
        return micros(now.plus(failures < RETRY_WAITS.size() ? RETRY_WAITS.get(failures) : LAST_PURGE_WAIT));
    }

    /** 로컬 정리를 마친 뒤 늦은 파일이 나타나 처음부터 다시 한다. 아직 마치지 않았으면 그 정리가 함께 지우므로 false다. */
    public boolean purgeAgain() {
        if (localPurgedAt == null) {
            return false;
        }
        localPurgedAt = null;
        purgedAt = null;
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

    public String getProcessToken() {
        return processToken;
    }

    public Instant getProcessStartedAt() {
        return processStartedAt;
    }

    public HoldReason getHoldReason() {
        return holdReason;
    }

    public ProcessStage getFailedStage() {
        return failedStage;
    }

    public Long getFailedElapsedMs() {
        return failedElapsedMs;
    }

    public Instant getResultInvalidatedAt() {
        return resultInvalidatedAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public int getFailureCount() {
        return failureCount;
    }

    public Instant getNextRetryAt() {
        return nextRetryAt;
    }

    public boolean isBoundaryForced() {
        return boundaryForced;
    }

    public HoldReason getIngestHold() {
        return ingestHold;
    }

    public long getSourceMissingMs() {
        return sourceMissingMs;
    }

    public Instant getWithdrawnAt() {
        return withdrawnAt;
    }

    /** 공개한 녹화의 방송 종료 시각. 아직 채우지 않았으면 null이다. */
    public Instant getBroadcastEndedAt() {
        return broadcastEndedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public int getLocalPurgeFailureCount() {
        return localPurgeFailureCount;
    }

    public Instant getLocalPurgeNextAt() {
        return localPurgeNextAt;
    }

    public int getObjectPurgeFailureCount() {
        return objectPurgeFailureCount;
    }

    public Instant getObjectPurgeNextAt() {
        return objectPurgeNextAt;
    }

    public Instant getLocalPurgedAt() {
        return localPurgedAt;
    }

    public Instant getPurgedAt() {
        return purgedAt;
    }
}
