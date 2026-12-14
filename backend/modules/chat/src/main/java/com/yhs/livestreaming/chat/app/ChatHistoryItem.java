package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.chat.domain.MessageType;
import java.time.Instant;

/** 기록 조회 항목(원문 4.4 7필드, CH-D012 (4)). 닉네임은 조회 시점의 회원 닉네임이다(CH-D009). */
public record ChatHistoryItem(long messageId, long broadcastId, long senderId, String senderNickname,
                              MessageType messageType, String content, Instant createdAt) {
}
