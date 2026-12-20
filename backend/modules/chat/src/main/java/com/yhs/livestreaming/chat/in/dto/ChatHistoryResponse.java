package com.yhs.livestreaming.chat.in.dto;

import com.yhs.livestreaming.chat.app.ChatHistoryPage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 기록 조회 한 페이지(CH-D012 (4), CH-D040). 기본·before는 messageId 내림차순, after는 오름차순이다. */
@Schema(description = "채팅 기록 한 페이지. 기본·before 조회는 messageId 내림차순(최신 먼저), after 조회는 오름차순")
public record ChatHistoryResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 페이지의 메시지") List<ChatMessageResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "같은 방향 다음 페이지 요청의 before 또는 after 값. hasNext가 거짓이면 null", example = "972",
                nullable = true) Long nextCursor,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "같은 방향으로 메시지가 더 있는지", example = "true") boolean hasNext) {

    public static ChatHistoryResponse from(ChatHistoryPage page) {
        return new ChatHistoryResponse(page.items().stream().map(ChatMessageResponse::from).toList(),
                page.nextCursor(), page.hasNext());
    }
}
