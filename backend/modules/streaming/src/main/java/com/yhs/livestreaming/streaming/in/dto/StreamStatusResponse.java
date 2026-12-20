package com.yhs.livestreaming.streaming.in.dto;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.streaming.app.StreamStatus;
import io.swagger.v3.oas.annotations.media.Schema;

/** 송출 상태 응답(ST-D032). */
@Schema(description = "송출 상태")
public record StreamStatusResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 상태") BroadcastState status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "서버에 기록된 유효 송출 세션이 ACTIVE(송출 확인됨)인지. 실제 연결·재생 가능 여부를 보장하지 않는다. "
                + "방송 상태와 일시적으로 다를 수 있다(예: LIVE인데 false)")
        boolean publishConfirmed) {

    public static StreamStatusResponse from(StreamStatus streamStatus) {
        return new StreamStatusResponse(streamStatus.broadcastId(), streamStatus.status(),
                streamStatus.publishConfirmed());
    }
}
