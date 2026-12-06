package com.yhs.livestreaming.member.out;

import com.yhs.livestreaming.member.app.profile.MemberStatusLockStore;
import com.yhs.livestreaming.member.domain.AccountStatus;
import java.time.Duration;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * {@link MemberStatusLockStore}의 JPA 구현(MB-D049). 자기 트랜잭션을 열지 않고 호출자 트랜잭션에 참여한다(트랜잭션 확인은
 * 공개 계약 구현이 MANDATORY로 한다). {@code lock_timeout} 읽기·설정·잠금 조회·복원은 모두 같은 연결의 같은 트랜잭션이다.
 */
@Repository
public class MemberStatusLockStoreAdapter implements MemberStatusLockStore {

    private final MemberJpaRepository jpa;

    MemberStatusLockStoreAdapter(MemberJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public Optional<AccountStatus> lockStatusForShare(long memberId, Duration lockTimeout) {
        if (lockTimeout == null || lockTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("lock timeout은 1ms 이상이어야 한다(0ms는 무기한 대기)");
        }
        String previous = jpa.currentLockTimeout();
        jpa.setLocalLockTimeout(lockTimeout.toMillis() + "ms");
        Optional<AccountStatus> status = jpa.findAccountStatusForShare(memberId).map(AccountStatus::valueOf);
        jpa.setLocalLockTimeout(previous); // 성공 경로만 복원한다. 실패하면 위에서 예외가 그대로 나간다.
        return status;
    }
}
