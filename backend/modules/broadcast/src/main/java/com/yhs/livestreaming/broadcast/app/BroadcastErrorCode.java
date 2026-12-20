package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** broadcast 모듈 오류 코드(G-D003). detail은 사용자에게 보여 줄 기본 문구다. */
public enum BroadcastErrorCode implements ErrorCode {
    /** 없는 방송과 논리 삭제된 방송을 구분하지 않는다(BC-D026). */
    BROADCAST_NOT_FOUND(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND", "방송을 찾을 수 없습니다."),
    BROADCAST_DELETE_NOT_ALLOWED(HttpStatus.CONFLICT, "BROADCAST_DELETE_NOT_ALLOWED", "방송 중이거나 재연결 대기 중에는 삭제할 수 없습니다."),
    BROADCAST_CHANGE_CONFLICT(HttpStatus.CONFLICT, "BROADCAST_CHANGE_CONFLICT", "방송이 변경되었습니다. 최신 상태를 확인한 뒤 다시 요청해 주세요."),
    /** 화면이 확인한 회원과 인증된 회원이 다른 생성 요청. 문자열·상태만 Member와 같고 그 Enum은 참조하지 않는다(BC-D077 (1), G-D026 (5)). */
    EXPECTED_MEMBER_MISMATCH(HttpStatus.CONFLICT, "MEMBER_EXPECTED_MEMBER_MISMATCH",
            "로그인한 회원이 바뀌었습니다. 화면을 새로 고친 뒤 다시 시도해 주세요.");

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
