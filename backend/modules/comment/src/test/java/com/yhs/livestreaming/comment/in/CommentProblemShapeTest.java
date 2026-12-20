package com.yhs.livestreaming.comment.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.comment.domain.InvalidCommentContentException;
import com.yhs.livestreaming.comment.domain.InvalidCommentContentException.Reason;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** RF-02 F04: 공통 팩토리로 바꾼 뒤에도 기존 조립(CM-D013·CM-D017)과 필드·값이 같다(G-D003). */
class CommentProblemShapeTest {

    @Test
    void changeConflictKeepsTheExistingProblemShape() {
        ResponseEntity<ProblemDetail> response = new ApiV1CommentController(null, null, null)
                .handleChangeConflict(new OptimisticLockingFailureException("version"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isEqualTo(problem(HttpStatus.CONFLICT,
                "댓글이 변경되었습니다. 최신 상태를 확인한 뒤 다시 요청해 주세요.", "COMMENT_CHANGE_CONFLICT", null));
        assertThat(response.getBody().getProperties()).containsOnlyKeys("code");
    }

    @Test
    void invalidContentKeepsTheExistingProblemShape() {
        ResponseEntity<ProblemDetail> response = CommentContentProblems.of(new InvalidCommentContentException(Reason.BLANK));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(problem(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다.",
                "COMMON_INVALID_INPUT", List.of(Map.of("field", "content", "message", "댓글 내용을 입력해 주세요."))));
        assertThat(response.getBody().getProperties().keySet()).containsExactly("code", "errors");
    }

    @Test
    void callerBugKeepsTheExistingProblemShape() {
        ResponseEntity<ProblemDetail> response =
                CommentContentProblems.of(new InvalidCommentContentException(Reason.NOT_NORMALIZED));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isEqualTo(problem(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.",
                "COMMON_INTERNAL_ERROR", null));
        assertThat(response.getBody().getProperties()).containsOnlyKeys("code");
    }

    private static ProblemDetail problem(HttpStatus status, String detail, String code, Object errors) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setProperty("code", code);
        if (errors != null) {
            body.setProperty("errors", errors);
        }
        return body;
    }
}
