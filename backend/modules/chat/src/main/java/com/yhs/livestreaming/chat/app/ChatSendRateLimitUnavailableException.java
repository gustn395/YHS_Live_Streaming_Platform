package com.yhs.livestreaming.chat.app;

/**
 * 전송 제한을 판정할 수 없음(CH-D027 (2)). 원본 예외는 붙이지 않고 실패 종류(예외 클래스 이름 또는 결과 형식 오류)만 담는다. 원본
 * 메시지에 접속 정보·Redis 명령이 섞일 수 있어서다(CH-D027 (3)).
 */
public class ChatSendRateLimitUnavailableException extends RuntimeException {

    private final String failureType;

    public ChatSendRateLimitUnavailableException(String failureType) {
        super("chat send rate limit unavailable", null, false, false);
        this.failureType = failureType;
    }

    /** 로그에 남겨도 되는 실패 종류. */
    public String failureType() {
        return failureType;
    }
}
