package com.yhs.livestreaming.member.app.credential;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.password.BreachedPasswordChecker;
import com.yhs.livestreaming.member.app.password.PasswordPolicy;
import com.yhs.livestreaming.member.app.password.PasswordViolation;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 변경·재설정의 새 비밀번호 검사(MB-D026·MB-D005·MB-D010): 길이·문맥 단어를 먼저 보고, 통과하면 유출 비밀번호를 확인한다.
 * 같은 비밀번호 재사용은 거부하지 않는다(MB-D033). 트랜잭션 밖에서 부른다.
 */
@Component
public class NewPasswordCheck {

    private final PasswordPolicy policy;
    private final BreachedPasswordChecker breached;

    public NewPasswordCheck(PasswordPolicy policy, BreachedPasswordChecker breached) {
        this.policy = policy;
        this.breached = breached;
    }

    public void verify(String rawPassword, String username) {
        List<PasswordViolation> violations = policy.check(rawPassword, username);
        if (!violations.isEmpty()) {
            throw new NewPasswordRejectedException(violations);
        }
        switch (breached.check(rawPassword)) {
            case BREACHED -> throw new BusinessException(MemberErrorCode.PASSWORD_BREACHED,
                    MemberErrorCode.PASSWORD_BREACHED.detail());
            case UNAVAILABLE -> throw new BusinessException(MemberErrorCode.PASSWORD_CHECK_UNAVAILABLE,
                    MemberErrorCode.PASSWORD_CHECK_UNAVAILABLE_FOR_CHANGE_DETAIL);
            case NOT_BREACHED -> {
                // 통과
            }
        }
    }
}
