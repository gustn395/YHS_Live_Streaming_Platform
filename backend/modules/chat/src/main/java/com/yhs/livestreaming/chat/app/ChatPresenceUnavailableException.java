package com.yhs.livestreaming.chat.app;

/**
 * 접속 기록 저장소(Redis)를 쓰거나 읽지 못했다(CH-D048). 원본 예외는 붙이지 않고 실패 종류(예외 클래스 이름 또는 결과 형식 오류)만 담는다.
 * 원본 메시지에 접속 정보·Redis 명령이 섞일 수 있어서다.
 */
public class ChatPresenceUnavailableException extends RuntimeException {

    private final String failureType;

    public ChatPresenceUnavailableException(String failureType) {
        super("chat presence unavailable", null, false, false);
        this.failureType = failureType;
    }

    /** 로그에 남겨도 되는 실패 종류. */
    public String failureType() {
        return failureType;
    }
}
