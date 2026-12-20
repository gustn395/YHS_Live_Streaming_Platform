package com.yhs.livestreaming.streaming.in.dto;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.streaming.app.StoppedStream;
import io.swagger.v3.oas.annotations.media.Schema;

/** 종료 응답(ST-D036). */
@Schema(description = "종료 결과")
public record StreamStopResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "방송 상태. 항상 ENDED", example = "ENDED") BroadcastState status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "끊어야 할 송출 연결의 종료를 모두 확인했는지(대상이 없어도 true). false면 방송은 끝났지만 송출이 남아 있을 수 "
                + "있으므로 다시 요청한다. true여도 모든 시청자의 재생이 즉시 멈추는 것은 보장하지 않는다")
        boolean mediaStopped) {

    public static StreamStopResponse from(StoppedStream stopped) {
        return new StreamStopResponse(stopped.broadcastId(), stopped.status(), stopped.mediaStopped());
    }
}
