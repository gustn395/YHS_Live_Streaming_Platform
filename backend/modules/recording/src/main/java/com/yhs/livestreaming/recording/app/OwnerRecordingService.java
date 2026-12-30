package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.recording.app.OwnerRecording.HoldCode;
import com.yhs.livestreaming.recording.app.OwnerRecording.Status;
import com.yhs.livestreaming.recording.app.OwnerRecording.StopCode;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 소유자가 보는 녹화 상태(RC-D083). 소유자를 확인하기 전에는 녹화를 읽지 않아 다른 회원에게 녹화가 있는지도 드러나지 않는다. 아래 {@code switch}에
 * default를 두지 않는다. 내부 상태나 사유가 늘면 컴파일이 실패해 API에 어떻게 보일지 정하게 된다.
 */
@Service
public class OwnerRecordingService {

    private final BroadcastQueryApi broadcasts;
    private final RecordingRepository recordings;
    private final Clock clock;

    public OwnerRecordingService(BroadcastQueryApi broadcasts, RecordingRepository recordings, Clock clock) {
        this.broadcasts = broadcasts;
        this.recordings = recordings;
        this.clock = clock;
    }

    /** @throws BusinessException 방송 없음·삭제(404), 타인(403), 녹화 없음(404) */
    @Transactional(readOnly = true)
    public OwnerRecording get(long broadcastId, long memberId) {
        BroadcastStatusView broadcast = broadcasts.findStatus(broadcastId)
                .orElseThrow(RecordingErrorCode.BROADCAST_NOT_FOUND::toException);
        if (broadcast.ownerId() != memberId) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "녹화 상태를 볼 권한이 없습니다.");
        }
        Recording recording = recordings.findByBroadcastId(broadcastId)
                .orElseThrow(RecordingErrorCode.NOT_FOUND::toException);
        if (recording.isDeleted()) {
            // 물리 정리의 진행은 보이지 않는다(RC-D075). 남아 있는 보류 이유와 만료 시각도 뜻이 없다
            return new OwnerRecording(recording.getId(), broadcastId, Status.DELETED,
                    codeOf(recording.getStopReason()), null, null);
        }
        // 공개를 내린 녹화에도 종료 시각은 남아 있다
        Instant expiresAt = !recording.isPublished() || recording.getBroadcastEndedAt() == null ? null
                : recording.getBroadcastEndedAt().plus(ReplayEligibility.RETENTION);
        return new OwnerRecording(recording.getId(), broadcastId, statusOf(recording, expiresAt),
                codeOf(recording.getStopReason()), codeOf(recording.getHoldReason()), expiresAt);
    }

    private Status statusOf(Recording recording, Instant expiresAt) {
        return switch (recording.getStatus()) {
            case RECORDING -> recording.getIngestFinishedAt() == null ? Status.RECORDING : Status.PROCESSING;
            case PROCESSING, PROCESSED -> Status.PROCESSING;
            // 종료 시각을 채우기 전에는 공개 조회에 나오지 않는다(RC-D081 (2))
            case PUBLISHED -> expiresAt == null ? Status.PROCESSING
                    : clock.instant().isBefore(expiresAt) ? Status.PUBLISHED : Status.EXPIRED;
            case WITHHELD -> Status.WITHHELD;
            case UNAVAILABLE -> Status.UNAVAILABLE;
            case FAILED -> Status.FAILED;
        };
    }

    private static StopCode codeOf(StopReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case DURATION_LIMIT -> StopCode.DURATION_LIMIT;
            case SIZE_LIMIT -> StopCode.SIZE_LIMIT;
            case DISK_LOW -> StopCode.DISK_LOW;
            case DISK_UNKNOWN -> StopCode.DISK_UNKNOWN;
            case UNSUPPORTED_CODEC -> StopCode.UNSUPPORTED_CODEC;
            case STORAGE_LIMIT -> StopCode.STORAGE_LIMIT;
        };
    }

    private static HoldCode codeOf(HoldReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case LOST -> HoldCode.LOST;
            case UNDETERMINED -> HoldCode.UNDETERMINED;
            case UNSUPPORTED_TRACKS -> HoldCode.UNSUPPORTED_TRACKS;
            case BOUNDARY_UNKNOWN -> HoldCode.BOUNDARY_UNKNOWN;
        };
    }
}
