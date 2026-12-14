package com.yhs.livestreaming.chat.in.websocket;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;

/**
 * 전송 요청 본문(CH-D023 (1), stomp-protocol 3.2절). 작성자·방송은 받지 않는다(작성자는 서버 인증 결과, 방송은 Destination). 모르는
 * 필드는 이 DTO에서만 무시한다(전역 Jackson 설정은 바꾸지 않는다).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record ChatSendRequest(UUID clientMessageId, String content) {
}
