package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * streaming 모듈 오류 코드(G-D003, ST-D023, ST-D035, ST-D036, ST-D043). {@code BROADCAST_NOT_FOUND}는 broadcast와 같은 code 값이다(broadcast 오류
 * 코드 enum은 공개 계약이 아니라 참조하지 않는다). 403은 global {@code CommonErrorCode.ACCESS_DENIED}를 쓴다.
 */
public enum StreamingErrorCode implements ErrorCode {
    BROADCAST_NOT_FOUND(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND", "방송을 찾을 수 없습니다."),
    STREAM_NOT_STARTABLE(HttpStatus.CONFLICT, "STREAM_NOT_STARTABLE", "송출을 준비할 수 없는 방송 상태입니다."),
    STREAM_NOT_RECONNECTABLE(HttpStatus.CONFLICT, "STREAM_NOT_RECONNECTABLE", "재연결할 수 없는 방송 상태입니다."),
    STREAM_RECONNECT_EXPIRED(HttpStatus.CONFLICT, "STREAM_RECONNECT_EXPIRED", "재연결 가능 시간이 지났습니다."),
    STREAM_NOT_STOPPABLE(HttpStatus.CONFLICT, "STREAM_NOT_STOPPABLE", "종료할 수 없는 방송 상태입니다."),
    STREAM_SESSION_IN_USE(HttpStatus.CONFLICT, "STREAM_SESSION_IN_USE", "이미 송출 연결이 진행 중입니다."),
    STREAM_SESSION_CONFLICT(HttpStatus.CONFLICT, "STREAM_SESSION_CONFLICT", "다른 요청과 겹쳤습니다. 다시 시도해 주세요."),
    MEDIA_SERVER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_SERVER_UNAVAILABLE",
            "방송 서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String code;
    private final String detail;

    StreamingErrorCode(HttpStatus status, String code, String detail) {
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
