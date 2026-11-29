package com.yhs.livestreaming.member.in;

import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.credential.NewPasswordRejectedException;
import com.yhs.livestreaming.member.app.password.PasswordViolation;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * 새 비밀번호 정책 위반(MB-D026·MB-D005)을 다른 입력 오류와 같은 400 형식(G-D003: {@code code=COMMON_INVALID_INPUT},
 * {@code errors[]})으로 바꾼다. 정책 검사에 username이 필요해 Bean Validation이 아닌 서비스에서 검사하므로, 변경·재설정
 * 컨트롤러의 {@code @ExceptionHandler}가 이것을 쓴다(global 처리기는 바꾸지 않는다).
 */
final class NewPasswordProblems {

    static final String FIELD = "newPassword";

    private NewPasswordProblems() {
    }

    static ResponseEntity<ProblemDetail> of(NewPasswordRejectedException ex) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다.");
        body.setProperty("code", CommonErrorCode.INVALID_INPUT.code());
        List<Map<String, String>> errors = ex.violations().stream()
                .map(PasswordViolation::message)
                .map(message -> Map.of("field", FIELD, "message", message))
                .toList();
        body.setProperty("errors", errors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
