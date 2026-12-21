package com.yhs.livestreaming.chat.in.dto;

import com.yhs.livestreaming.chat.app.ChatHistoryItem;
import com.yhs.livestreaming.chat.domain.MessageType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 채팅 메시지 한 건(원문 4.4, CH-D012 (4)). */
@Schema(description = "채팅 메시지")
public record ChatMessageResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "메시지 ID. 화면 중복 제거와 커서 기준", example = "1001") long messageId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "작성자 회원 ID", example = "3") long senderId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "작성자 닉네임(조회 시점의 현재 닉네임, CH-D009)", example = "시청자01") String senderNickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "메시지 유형. 현재 TEXT만 있다", example = "TEXT") MessageType messageType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "본문", example = "안녕하세요!") String content,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "생성 시각(UTC)", example = "2026-11-17T01:00:00Z") Instant createdAt) {

    public static ChatMessageResponse from(ChatHistoryItem item) {
        return new ChatMessageResponse(item.messageId(), item.broadcastId(), item.senderId(), item.senderNickname(),
                item.messageType(), item.content(), item.createdAt());
    }
}
