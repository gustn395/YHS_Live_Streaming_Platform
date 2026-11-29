package com.yhs.livestreaming.member.app.credential;

import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter.FailureOutcome;
import java.time.Duration;
import java.util.Optional;

/**
 * 비밀번호 변경의 현재 비밀번호 실패 제한(MB-D033). 회원 ID 기준이고 로그인 실패 카운터(MB-D017)와 분리한다. 수치는 MB-D017과
 * 같다(10회 실패 시 15분 차단, 카운터는 마지막 실패 + 24시간).
 */
public interface PasswordChangeAttemptLimiter {

    Optional<Duration> blockedFor(long memberId);

    FailureOutcome recordFailure(long memberId);

    void recordSuccess(long memberId);
}
