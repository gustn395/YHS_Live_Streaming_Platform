package com.yhs.livestreaming.recording.in.dto;

import com.yhs.livestreaming.recording.app.Replay;
import com.yhs.livestreaming.recording.app.ReplayDetail;
import com.yhs.livestreaming.recording.domain.TimelineEntry;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** 다시보기 상세(RC-D083). 목록 항목의 값에 타임라인을 더한다. */
@Schema(description = "다시보기 상세")
public record RecordingDetailResponse(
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
                description = "만료 시각(방송 종료 30일 뒤). 이 시각부터 볼 수 없다") Instant expiresAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "영상 위치와 실제 시각의 대응. 영상 위치순이다") List<Section> timeline) {

    /** 영상의 한 구간. 구간 안에서는 영상 위치와 실제 시각이 같은 속도로 흐른다. */
    @Schema(name = "RecordingTimelineSection", description = "영상의 한 구간. 끊긴 동안은 영상에 없으므로 구간마다 실제 시각을 따로 계산한다")
    public record Section(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "구간이 시작하는 영상 위치(밀리초)", example = "0") long videoStartMs,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "구간이 끝나는 영상 위치(밀리초). 이 위치는 다음 구간에 속한다", example = "60000") long videoEndMs,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "videoStartMs의 실제 시각") Instant startedAt) {

        static Section from(TimelineEntry entry) {
            return new Section(entry.getVideoStartMs(), entry.getVideoEndMs(), entry.getStartedAt());
        }
    }

    public static RecordingDetailResponse from(ReplayDetail detail) {
        Replay replay = detail.replay();
        return new RecordingDetailResponse(replay.row().recordingId(), replay.row().broadcastId(), replay.title(),
                replay.row().ownerId(), replay.ownerNickname(), replay.startedAt(), replay.row().broadcastEndedAt(),
                replay.row().durationMs(), replay.isPartial(), replay.expiresAt(),
                detail.timeline().stream().map(Section::from).toList());
    }
}
