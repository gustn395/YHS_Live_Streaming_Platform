package com.yhs.livestreaming.recording.in.dto;

import com.yhs.livestreaming.recording.app.OwnerRecording;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 방송자에게만 보이는 녹화 상태(RC-D083). */
@Schema(description = "방송자가 보는 녹화 상태")
public record RecordingStatusResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "녹화 ID", example = "1") long recordingId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "RECORDING(녹화 파일을 모으는 중. 방송이 끝난 뒤에도 잠시 이 상태일 수 있다), PROCESSING(처리 중이거나 "
                        + "아직 공개 조회에 나오지 않음), PUBLISHED(공개), EXPIRED(만료), WITHHELD(공개 보류), "
                        + "UNAVAILABLE(볼 수 있는 녹화가 없음), FAILED(처리 실패. 자동으로 다시 처리하면 PROCESSING으로 바뀔 수 있다), "
                        + "DELETED(방송자가 다시보기를 삭제함. 다른 상태로 돌아가지 않는다). "
                        + "공개한 뒤 유실이 확인되면 PUBLISHED가 WITHHELD로 바뀔 수 있다") OwnerRecording.Status status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "녹화를 멈췄거나 허용하지 않은 이유. 없으면 null") OwnerRecording.StopCode stopReason,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "공개를 보류한 이유. status가 WITHHELD일 때만 있다. LOST(영상이나 음성이 빠졌거나 파일이 손상됨), "
                        + "UNDETERMINED(검사했지만 빈 시간의 원인을 알 수 없음), UNSUPPORTED_TRACKS(병합할 수 없는 트랙), "
                        + "BOUNDARY_UNKNOWN(녹화를 멈추기 전에 시작한 것이 확실한 파일이 없어 검사하지 않음)") OwnerRecording.HoldCode holdReason,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true,
                description = "만료 시각. status가 PUBLISHED나 EXPIRED일 때만 있다") Instant expiresAt) {

    public static RecordingStatusResponse from(OwnerRecording recording) {
        return new RecordingStatusResponse(recording.recordingId(), recording.broadcastId(), recording.status(),
                recording.stopReason(), recording.holdReason(), recording.expiresAt());
    }
}
