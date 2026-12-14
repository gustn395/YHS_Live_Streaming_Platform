package com.yhs.livestreaming.chat.app;

import java.util.UUID;

/** 메시지 전송 요청. 작성자는 입력 계층이 서버 인증 결과로 정한다(CH-D016 (1)). 본문은 정규화 전 원본이다. */
public record ChatSendCommand(long broadcastId, long senderId, UUID clientMessageId, String content) {
}
