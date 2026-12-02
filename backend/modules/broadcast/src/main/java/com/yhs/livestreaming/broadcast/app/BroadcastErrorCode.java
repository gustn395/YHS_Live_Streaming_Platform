package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** broadcast 모듈 오류 코드(G-D003). detail은 사용자에게 보여 줄 기본 문구다. */
public enum BroadcastErrorCode implements ErrorCode {
    /** 없는 방송과 논리 삭제된 방송을 구분하지 않는다(BC-D026). */
    BROADCAST_NOT_FOUND(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND", "방송을 찾을 수 없습니다.");

    private final HttpStatus status;
    private final String code;
    private final String detail;

    BroadcastErrorCode(HttpStatus status, String code, String detail) {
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
