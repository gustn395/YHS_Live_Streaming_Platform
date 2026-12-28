package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** chat 모듈 오류 코드(G-D003). detail은 사용자에게 보여 줄 기본 문구다. */
public enum ChatErrorCode implements ErrorCode {
    /** 없는 방송과 논리 삭제된 방송을 구분하지 않는다(CH-D011 (3)). 문자열은 Broadcast의 같은 코드와 같다. */
    BROADCAST_NOT_FOUND(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND", "방송을 찾을 수 없습니다."),
    /** 없는 메시지·다른 방송의 메시지·만료 메시지를 구분하지 않는다(CH-D035 (3)). */
    MESSAGE_NOT_FOUND(HttpStatus.NOT_FOUND, "CHAT_MESSAGE_NOT_FOUND", "메시지를 찾을 수 없습니다."),
    /** READY·INTERRUPTED·ENDED 방송으로의 일반 메시지 전송(CH-D020·CH-D022 (3)). STOMP 개인 오류로만 쓴다. */
    BROADCAST_NOT_LIVE(HttpStatus.CONFLICT, "CHAT_BROADCAST_NOT_LIVE", "방송 중일 때만 채팅을 보낼 수 있습니다."),
    /** 같은 clientMessageId에 다른 방송·본문(CH-D007·CH-D022 (3)). STOMP 개인 오류로만 쓴다. */
    MESSAGE_ID_CONFLICT(HttpStatus.CONFLICT, "CHAT_MESSAGE_ID_CONFLICT", "이미 다른 내용으로 보낸 메시지 ID입니다."),
    /** 저장 잠금 대기 한도 초과(CH-D021) 또는 서버 과부하(CH-D063), 다시 보내도 된다. STOMP 개인 오류로만 쓴다. */
    SEND_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "CHAT_SEND_BUSY", "잠시 뒤 다시 보내 주세요."),
    /** 시각 기준 기록 조회의 동시 실행 한도 초과(CH-D083). 기다리지 않고 거부하며 조회는 시작하지 않았다. */
    HISTORY_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "CHAT_HISTORY_BUSY", "잠시 뒤 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String code;
    private final String detail;

    ChatErrorCode(HttpStatus status, String code, String detail) {
        this.status = status;
        this.code = code;
        this.detail = detail;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }
}
