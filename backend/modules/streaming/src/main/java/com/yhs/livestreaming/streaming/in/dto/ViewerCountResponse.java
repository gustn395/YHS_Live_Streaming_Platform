package com.yhs.livestreaming.streaming.in.dto;

import com.yhs.livestreaming.streaming.app.ViewerCount;
import io.swagger.v3.oas.annotations.media.Schema;

/** 시청자 수 응답(ST-D045·ST-D047). */
@Schema(description = "시청자 수")
public record ViewerCountResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "연결이 성립한 시청(WHEP) 연결 수. 사람 수가 아니다(한 사람이 탭 두 개면 2). 짧은 캐시로 늦게 반영될 수 있다. "
                + "LIVE·INTERRUPTED가 아닌 방송은 0이고 이 0은 남은 연결의 종료를 보장하지 않는다. 집계할 수 없으면 null이다",
                example = "3", nullable = true)
        Integer viewerCount) {

    public static ViewerCountResponse from(ViewerCount count) {
        return new ViewerCountResponse(count.broadcastId(), count.viewerCount());
    }
}
