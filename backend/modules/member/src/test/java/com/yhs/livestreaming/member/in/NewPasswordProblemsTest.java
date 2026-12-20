package com.yhs.livestreaming.member.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.member.app.credential.NewPasswordRejectedException;
import com.yhs.livestreaming.member.app.password.PasswordViolation;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** RF-02 F04: 새 비밀번호 위반(MB-D026) 응답은 공통 팩토리로 바꾼 뒤에도 기존 조립과 필드·값·순서가 같다(G-D003). */
class NewPasswordProblemsTest {

    @Test
    void violationsKeepTheExistingProblemShape() {
        ResponseEntity<ProblemDetail> response = NewPasswordProblems.of(new NewPasswordRejectedException(
                List.of(PasswordViolation.TOO_SHORT, PasswordViolation.CONTEXT_WORD)));

        ProblemDetail expected = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다.");
        expected.setProperty("code", "COMMON_INVALID_INPUT");
        expected.setProperty("errors", List.of(
                Map.of("field", "newPassword", "message", "비밀번호는 10자 이상이어야 합니다."),
                Map.of("field", "newPassword", "message", "아이디나 서비스 이름을 바탕으로 한 비밀번호는 쓸 수 없습니다.")));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(expected);
        assertThat(response.getBody().getProperties().keySet()).containsExactly("code", "errors");
    }
}
