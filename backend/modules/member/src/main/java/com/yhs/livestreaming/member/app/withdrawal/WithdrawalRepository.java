package com.yhs.livestreaming.member.app.withdrawal;

import com.yhs.livestreaming.member.domain.Member;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;

/**
 * 회원 탈퇴 저장 포트(MB-D045 ③④). 구현은 out 패키지의 JPA 어댑터다.
 */
public interface WithdrawalRepository {

    /**
     * 한 DB 트랜잭션·연결에서 {@code SET LOCAL lock_timeout} → 관리 변경과 같은 고정 키 advisory lock(MB-D037) → 그 회원의 OAuth
     * 연결 행 배타 잠금 → 회원 행 배타 잠금 순서로 잡고, DB에서 다시 읽은 회원을 {@code work}에 넘긴다. {@code work}가 끝나면 커밋하고,
     * 던지면 롤백한다. 잠금 대기 시간 초과·교착은 {@link org.springframework.dao.PessimisticLockingFailureException}으로 나온다.
     */
    <T> T withWithdrawalLock(long memberId, Duration lockTimeout, Function<Optional<Member>, T> work);

    /** {@code work} 안에서: {@code excludedId}를 뺀 ACTIVE ADMIN 수. */
    long countActiveAdminsExcept(long excludedId);

    /**
     * {@code work} 안에서: ACTIVE 회원을 WITHDRAWN으로 바꾸고 개인정보를 익명화한다(username·password_hash NULL,
     * email {@code withdrawn-<id>@withdrawn.invalid}, nickname "탈퇴한 회원", email_verified false). 바뀐 행 수를 돌려준다.
     */
    int anonymize(long memberId, Instant now);

    /** {@code work} 안에서: 그 회원의 OAuth 연결 행을 지우고 flush한다. 지운 행 수를 돌려준다. */
    int deleteLinks(long memberId);
}
