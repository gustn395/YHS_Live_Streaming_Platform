package com.yhs.livestreaming.comment.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.comment.domain.InvalidCommentContentException;
import com.yhs.livestreaming.comment.domain.InvalidCommentContentException.Reason;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** 본문 거부 사유를 응답으로 바꾸는 규칙(CM-D013, CM-T006). 내부 예외 메시지는 응답에 쓰지 않는다. */
class CommentContentProblemsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            BLANK               | 댓글 내용을 입력해 주세요.
            TOO_LONG            | 댓글은 1000자 이하여야 합니다.
            CONTROL_CHARACTER   | 댓글에 쓸 수 없는 제어 문자가 있습니다.
            MALFORMED_SURROGATE | 댓글에 올바르지 않은 문자가 있습니다.
            """)
    void userInputViolationIsA400WithTheContentField(Reason reason, String message) {
        InvalidCommentContentException ex = new InvalidCommentContentException(reason);

        ResponseEntity<ProblemDetail> response = CommentContentProblems.of(ex);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().getProperties()).containsEntry("code", "COMMON_INVALID_INPUT")
                .containsEntry("errors", List.of(Map.of("field", "content", "message", message)));
        assertThat(response.getBody().toString()).doesNotContain(ex.getMessage()).doesNotContain(reason.name());
    }

    @Test
    void callerBugIsA500WithoutInternalDetails() { // 사용자 입력 오류가 아니다(docs/comment/module.md 2장)
        InvalidCommentContentException ex = new InvalidCommentContentException(Reason.NOT_NORMALIZED);

        ResponseEntity<ProblemDetail> response = CommentContentProblems.of(ex);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().getProperties()).containsEntry("code", "COMMON_INTERNAL_ERROR")
                .doesNotContainKey("errors");
        assertThat(response.getBody().toString()).doesNotContain(ex.getMessage()).doesNotContain("NOT_NORMALIZED");
    }
}
