package com.yhs.livestreaming.chat.in;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** RF-02 F04: 경로·쿼리 타입 오류(CH-D012 (2)) 응답은 공통 팩토리로 바꾼 뒤에도 기존 조립과 필드·값이 같다(G-D003). */
class ChatTypeMismatchProblemTest {

    @Test
    void typeMismatchKeepsTheExistingProblemShape() throws NoSuchMethodException {
        MethodParameter parameter = new MethodParameter(Object.class.getMethod("equals", Object.class), 0);
        MethodArgumentTypeMismatchException ex =
                new MethodArgumentTypeMismatchException("abc", Long.class, "before", parameter, null);

        ResponseEntity<ProblemDetail> response = new ApiV1ChatController(null, null, null).handleTypeMismatch(ex);

        ProblemDetail expected = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "before 값은 범위 안의 정수여야 합니다.");
        expected.setProperty("code", "COMMON_INVALID_INPUT");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(expected);
        assertThat(response.getBody().getProperties()).containsOnlyKeys("code");
        assertThat(response.getBody().toString()).doesNotContain("abc"); // 입력 값은 되돌려 쓰지 않는다
    }
}
