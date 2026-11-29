package com.yhs.livestreaming.member.app.credential;

import com.yhs.livestreaming.member.app.password.PasswordViolation;
import java.util.List;

/**
 * 새 비밀번호가 정책(MB-D026·MB-D005)을 어겼다. 입력 계층이 400 {@code COMMON_INVALID_INPUT} + {@code errors[]}(필드
 * {@code newPassword})로 바꾼다. 메시지에 입력값을 넣지 않는다.
 */
public class NewPasswordRejectedException extends RuntimeException {

    private final transient List<PasswordViolation> violations;

    public NewPasswordRejectedException(List<PasswordViolation> violations) {
        super("새 비밀번호가 정책을 어겼다");
        this.violations = List.copyOf(violations);
    }

    public List<PasswordViolation> violations() {
        return violations;
    }
}
