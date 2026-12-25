package com.yhs.livestreaming.chat.in.dto;

import com.yhs.livestreaming.chat.app.ChatHistoryItem;
import com.yhs.livestreaming.chat.domain.MessageType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 채팅 메시지 한 건(원문 4.4, CH-D012 (4), 후원 필드 CH-D072, 회원 ID CH-D077). */
@Schema(description = "채팅 메시지")
public record ChatMessageResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "메시지 ID. 화면 중복 제거와 커서 기준", example = "1001") long messageId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "작성자 회원 ID. 후원 메시지는 공개하지 않아 null이다", example = "3",
                nullable = true) Long senderId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "작성자 닉네임(조회 시점의 현재 닉네임, CH-D009)", example = "시청자01") String senderNickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "메시지 유형. TEXT는 회원이 보낸 메시지, DONATION은 후원 메시지", example = "TEXT") MessageType messageType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "본문. 메시지 없는 후원만 null이다", example = "안녕하세요!",
                nullable = true) String content,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "후원 금액(원). TEXT는 null이다", example = "5000", nullable = true) Long donationAmount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "생성 시각(UTC)", example = "2026-11-17T01:00:00Z") Instant createdAt) {

    public static ChatMessageResponse from(ChatHistoryItem item) {
        return new ChatMessageResponse(item.messageId(), item.broadcastId(), item.senderId(), item.senderNickname(),
                item.messageType(), item.content(), item.donationAmount(), item.createdAt());
    }
}
