package com.yhs.livestreaming.chat.in.dto;

import com.yhs.livestreaming.chat.app.ChatConnectionCount;
import io.swagger.v3.oas.annotations.media.Schema;

/** 채팅 접속자 수 응답(CH-D047). 집계할 수 없으면 값이 null이고 필드는 그대로 있다(CH-D048). */
@Schema(description = "채팅 접속자 수")
public record ChatConnectionCountResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "채팅을 구독 중인 연결 수(사람 수가 아니다). 지금 집계할 수 없으면 null이며 0과 다르다", example = "42",
                nullable = true) Long connectionCount) {

    public static ChatConnectionCountResponse from(ChatConnectionCount count) {
        return new ChatConnectionCountResponse(count.broadcastId(), count.connectionCount());
    }
}
