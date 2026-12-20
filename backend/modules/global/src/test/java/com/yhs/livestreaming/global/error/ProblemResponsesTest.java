package com.yhs.livestreaming.global.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * GL-T026: 모듈이 쓰는 오류 응답 공개 팩토리(RF-02 F04). 형식(G-D003)은 모듈이 직접 조립하던 것과 같아야 한다:
 * 상태·detail·{@code code}만 두고, 입력 오류만 {@code errors[]}를 더한다. 다른 필드는 더하지 않는다.
 */
class ProblemResponsesTest {

    @Test
    void ofUsesTheErrorCodeStatusAndAddsOnlyTheCode() {
        ResponseEntity<ProblemDetail> response = ProblemResponses.of(CommonErrorCode.INTERNAL_ERROR, "서버 오류가 발생했습니다.");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        ProblemDetail body = response.getBody();
        assertThat(body.getStatus()).isEqualTo(500);
        assertThat(body.getDetail()).isEqualTo("서버 오류가 발생했습니다.");
        assertThat(body.getType()).isEqualTo(ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR).getType());
        assertThat(body.getInstance()).isNull();
        assertThat(body.getProperties()).containsExactly(Map.entry("code", "COMMON_INTERNAL_ERROR"));
        assertThat(body).isEqualTo(legacy(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.",
                "COMMON_INTERNAL_ERROR", null));
    }

    @Test
    void invalidInputIsTheCommonBadRequestWithFieldErrors() {
        List<Map<String, String>> errors = List.of(Map.of("field", "content", "message", "댓글 내용을 입력해 주세요."));

        ResponseEntity<ProblemDetail> response = ProblemResponses.invalidInput(errors);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ProblemDetail body = response.getBody();
        assertThat(body.getDetail()).isEqualTo("요청 값이 올바르지 않습니다.");
        assertThat(body.getProperties()).containsOnlyKeys("code", "errors");
        assertThat(body.getProperties().keySet()).containsExactly("code", "errors"); // 직렬화 순서도 그대로
        assertThat(body).isEqualTo(legacy(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다.",
                "COMMON_INVALID_INPUT", errors));
    }

    /** RF-02 전에 모듈이 직접 조립하던 방식(비교 기준). */
    private static ProblemDetail legacy(HttpStatus status, String detail, String code, Object errors) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setProperty("code", code);
        if (errors != null) {
            body.setProperty("errors", errors);
        }
        return body;
    }
}
