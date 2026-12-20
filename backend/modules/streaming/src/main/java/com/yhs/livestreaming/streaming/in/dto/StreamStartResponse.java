package com.yhs.livestreaming.streaming.in.dto;

import com.yhs.livestreaming.streaming.app.StartedStream;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** 송출 준비 응답(ST-D020 (1)·ST-D022). {@code publishCredential}은 1회용 원문이며 이 응답에만 있다. {@link #toString()}은 원문을 가린다. */
@Schema(description = "송출 준비 결과")
public record StreamStartResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "송출 세션 ID", example = "3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b") UUID streamSessionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "WHIP 송출 주소. 경로에 송출 경로 식별자가 들어간다",
                example = "https://192.168.0.10:8443/live/0123456789abcdef0123456789abcdef/whip") String publishUrl,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "1회용 송출 자격증명(WHIP Authorization: Bearer 값). 다시 조회할 수 없다",
                example = "k3J8vQ2mX9pL4sT7wY1zB6nC0dF5gH8jR2uV9xA3eE") String publishCredential,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "자격증명 만료 시각(이 시각 이후 송출 연결을 시작할 수 없다)", example = "2026-12-10T12:05:00Z")
        Instant credentialExpiresAt) {

    public static StreamStartResponse from(StartedStream started) {
        return new StreamStartResponse(started.broadcastId(), started.streamSessionId(), started.publishUrl(),
                started.publishCredential(), started.credentialExpiresAt());
    }

    @Override
    public String toString() {
        return "StreamStartResponse[broadcastId=" + broadcastId + ", streamSessionId=" + streamSessionId
                + ", publishUrl=" + publishUrl + ", publishCredential=***, credentialExpiresAt=" + credentialExpiresAt + "]";
    }
}
