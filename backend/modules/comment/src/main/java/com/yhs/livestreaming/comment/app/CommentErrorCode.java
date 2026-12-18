package com.yhs.livestreaming.comment.app;

import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** comment 모듈 오류 코드(G-D003). detail은 사용자에게 보여 줄 기본 문구다. */
public enum CommentErrorCode implements ErrorCode {
    /** 없는 방송과 삭제된 방송을 구분하지 않는다. 문자열만 Broadcast와 같고 그 Enum은 참조하지 않는다(CM-D013). */
    BROADCAST_NOT_FOUND(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND", "방송을 찾을 수 없습니다."),
    /** 없는 댓글, 다른 방송의 댓글, 삭제된 댓글의 수정을 구분하지 않는다(CM-D018). */
    COMMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "댓글을 찾을 수 없습니다."),
    /** 겹친 변경에서 진 요청. 서버는 다시 시도하지 않는다(CM-D017, CM-D018). */
    COMMENT_CHANGE_CONFLICT(HttpStatus.CONFLICT, "COMMENT_CHANGE_CONFLICT", "댓글이 변경되었습니다. 최신 상태를 확인한 뒤 다시 요청해 주세요."),
    /** 화면이 보여 준 회원과 인증된 회원이 다른 작성 요청. 문자열만 Member와 같고 그 Enum은 참조하지 않는다(CM-D024). */
    EXPECTED_MEMBER_MISMATCH(HttpStatus.CONFLICT, "MEMBER_EXPECTED_MEMBER_MISMATCH",
            "로그인한 회원이 바뀌었습니다. 화면을 새로 고친 뒤 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String code;
    private final String detail;

    CommentErrorCode(HttpStatus status, String code, String detail) {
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
