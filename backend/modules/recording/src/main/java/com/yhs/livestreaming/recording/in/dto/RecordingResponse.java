package com.yhs.livestreaming.recording.in.dto;

import com.yhs.livestreaming.recording.app.Replay;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 다시보기 목록의 한 항목(RC-D080). 멈춘 이유와 Storage의 객체 이름은 넣지 않는다. */
@Schema(description = "다시보기")
public record RecordingResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "녹화 ID", example = "1") long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 제목", example = "Spring Boot 방송") String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송자 회원 ID", example = "3") long ownerId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송자 닉네임", example = "방송자") String ownerNickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 시작 시각") Instant startedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 종료 시각") Instant endedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "영상 길이(밀리초)", example = "3600000") long durationMs,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "일부 녹화. true면 방송 도중 녹화가 멈춰 방송의 뒷부분이 없다") boolean partial,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "만료 시각(방송 종료 30일 뒤). 이 시각부터 볼 수 없다") Instant expiresAt) {

    public static RecordingResponse from(Replay replay) {
        return new RecordingResponse(replay.row().recordingId(), replay.row().broadcastId(), replay.title(),
                replay.row().ownerId(), replay.ownerNickname(), replay.startedAt(), replay.row().broadcastEndedAt(),
                replay.row().durationMs(), replay.isPartial(), replay.expiresAt());
    }
}
