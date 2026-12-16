package com.yhs.livestreaming.comment.in;

import com.yhs.livestreaming.comment.domain.CommentContent;
import com.yhs.livestreaming.comment.domain.InvalidCommentContentException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * 댓글 본문 거부 사유(CM-D008)를 다른 입력 오류와 같은 400 형식(G-D003: {@code code=COMMON_INVALID_INPUT}, {@code errors[]})으로
 * 바꾼다(CM-D013). 내부 예외 메시지와 입력 원문은 응답에 넣지 않는다. global 처리기는 바꾸지 않는다.
 */
final class CommentContentProblems {

    private static final Logger log = LoggerFactory.getLogger(CommentContentProblems.class);
    private static final String FIELD = "content";

    private CommentContentProblems() {
    }

    static ResponseEntity<ProblemDetail> of(InvalidCommentContentException ex) {
        return switch (ex.reason()) {
            case BLANK -> invalidInput("댓글 내용을 입력해 주세요.");
            case TOO_LONG -> invalidInput("댓글은 " + CommentContent.MAX_CODE_POINTS + "자 이하여야 합니다.");
            case CONTROL_CHARACTER -> invalidInput("댓글에 쓸 수 없는 제어 문자가 있습니다.");
            case MALFORMED_SURROGATE -> invalidInput("댓글에 올바르지 않은 문자가 있습니다.");
            case NOT_NORMALIZED -> { // 사용자 입력이 아니라 호출 코드의 오류다
                log.error("정규화하지 않은 본문으로 CommentContent를 만들었다", ex);
                yield problem(CommonErrorCode.INTERNAL_ERROR, "서버 오류가 발생했습니다.");
            }
        };
    }

    private static ResponseEntity<ProblemDetail> invalidInput(String message) {
        ResponseEntity<ProblemDetail> response = problem(CommonErrorCode.INVALID_INPUT, "요청 값이 올바르지 않습니다.");
        response.getBody().setProperty("errors", List.of(Map.of("field", FIELD, "message", message)));
        return response;
    }

    private static ResponseEntity<ProblemDetail> problem(CommonErrorCode error, String detail) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(error.status(), detail);
        body.setProperty("code", error.code());
        return ResponseEntity.status(error.status()).body(body);
    }
}
