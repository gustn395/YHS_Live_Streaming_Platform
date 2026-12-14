package com.yhs.livestreaming.chat.in.dto;

import com.yhs.livestreaming.chat.app.ChatHistoryPage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 기록 조회 한 페이지(CH-D012 (4)). messageId 내림차순(최신 먼저). */
@Schema(description = "채팅 기록 한 페이지(messageId 내림차순, 최신 먼저)")
public record ChatHistoryResponse(
        @Schema(description = "이 페이지의 메시지") List<ChatMessageResponse> items,
        @Schema(description = "다음(더 오래된) 페이지 요청의 before 값. hasNext가 거짓이면 null", example = "972",
                nullable = true) Long nextCursor,
        @Schema(description = "더 오래된 메시지가 있는지", example = "true") boolean hasNext) {

    public static ChatHistoryResponse from(ChatHistoryPage page) {
        return new ChatHistoryResponse(page.items().stream().map(ChatMessageResponse::from).toList(),
                page.nextCursor(), page.hasNext());
    }
}
