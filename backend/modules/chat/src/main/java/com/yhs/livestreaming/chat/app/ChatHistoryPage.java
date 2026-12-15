package com.yhs.livestreaming.chat.app;

import java.util.List;

/**
 * 기록 조회 한 페이지(CH-D012 (4), CH-D040). 이전 방향은 내림차순, 이후 방향은 오름차순이다. {@code nextCursor}는 {@code hasNext}가 참일 때만 마지막 항목의 messageId이고, 거짓이면 null이다.
 */
public record ChatHistoryPage(List<ChatHistoryItem> items, Long nextCursor, boolean hasNext) {

    public ChatHistoryPage {
        items = List.copyOf(items);
    }

    static ChatHistoryPage empty() {
        return new ChatHistoryPage(List.of(), null, false);
    }
}
