package com.yhs.livestreaming.recording.app;

/** 업로드나 Storage 요청을 끝내지 못했다. 메시지에 주소·키·서명을 넣지 않는다. */
public class UploadException extends Exception {

    public enum Reason {
        /** 연결 실패, 시간 초과, 5xx, 429처럼 기다리면 풀리는 것(RC-D053 (1)). */
        TEMPORARY,
        /** 인증, 권한, 버킷 없음, 주소처럼 다시 해도 같은 것(RC-D053 (2)). */
        MISCONFIGURED,
        /** 같은 이름의 객체가 이미 있다. 덮어쓰지 않았다. */
        EXISTS,
        /** 로컬 결과가 후처리 검증 때와 다르다. 객체를 완성하지 않았다. */
        CHANGED,
        /** 로컬 결과를 읽지 못했다. */
        UNREADABLE,
        /** Backend가 종료 중이다. */
        CANCELLED
    }

    private final Reason reason;

    public UploadException(Reason reason, String message) {
        this(reason, message, null);
    }

    public UploadException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
