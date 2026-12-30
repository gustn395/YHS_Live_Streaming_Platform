package com.yhs.livestreaming.recording.app;

/** 후처리를 끝까지 하지 못했다. 입력이 손상된 것은 여기에 들지 않는다(판정 결과로 돌려준다). */
public class PostprocessException extends Exception {

    public enum Reason {
        /** 외부 프로그램이나 입출력이 실패했거나 병합 결과가 검증을 통과하지 못했다. */
        FAILED,
        TIMED_OUT,
        /** 공간이 부족해 멈췄다. 처리 실패로 세지 않는다. */
        NO_SPACE,
        /** FFmpeg를 쓸 수 없다(RC-D045 (4)). 처리 실패로 세지 않는다. */
        UNAVAILABLE,
        /** Backend가 종료 중이다. 처리 실패로 세지 않는다. */
        CANCELLED,
        /** 녹화 폴더를 읽지 못한다. 처리 실패로 세지 않는다(RC-D060 (3)). */
        UNREADABLE,
        /** 원본이 없거나 수집할 때와 다르다. 수집부터 다시 확인한다. */
        SOURCES_CHANGED
    }

    private final Reason reason;

    public PostprocessException(Reason reason, String message) {
        this(reason, message, null);
    }

    public PostprocessException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
