package com.yhs.livestreaming.streaming.in.dto;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.streaming.app.StreamPlayback;
import io.swagger.v3.oas.annotations.media.Schema;

/** 재생 정보 응답(ST-D031). 송출 경로 식별자는 {@code playbackUrl}의 경로에만 있다(ST-D022). */
@Schema(description = "재생 정보")
public record StreamPlaybackResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 상태") BroadcastState status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "WHEP 재생 주소. LIVE·INTERRUPTED일 때만 있고 READY·ENDED면 null이다. 주소가 있어도 실제 재생 가능을 "
                + "보장하지 않으며, INTERRUPTED에서 계속 연결을 시도하라는 뜻이 아니다",
                example = "https://localhost:8443/live/0123456789abcdef0123456789abcdef/whep", nullable = true)
        String playbackUrl) {

    public static StreamPlaybackResponse from(StreamPlayback playback) {
        return new StreamPlaybackResponse(playback.broadcastId(), playback.status(), playback.playbackUrl());
    }
}
