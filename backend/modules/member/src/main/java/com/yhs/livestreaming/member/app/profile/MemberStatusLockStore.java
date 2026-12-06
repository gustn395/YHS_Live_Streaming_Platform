package com.yhs.livestreaming.member.app.profile;

import com.yhs.livestreaming.member.domain.AccountStatus;
import java.time.Duration;
import java.util.Optional;

/**
 * 회원 상태 공유 잠금 저장 포트(MB-D049, app → out). 구현은 out 패키지의 JPA 어댑터다.
 */
public interface MemberStatusLockStore {

    /**
     * 호출자 트랜잭션 안에서 이 트랜잭션에만 {@code lockTimeout}을 걸고 회원 행을 {@code SELECT … FOR SHARE}로 잡아 상태만
     * 읽는다(Entity를 영속성 컨텍스트에 올리지 않는다). 성공하면 호출 전 {@code lock_timeout}으로 복원한다. 실패하면 복원하지
     * 않고(실패한 트랜잭션에서는 SQL을 더 실행할 수 없다) 원래 예외를 그대로 던진다. 회원이 없으면 비어 있다.
     */
    Optional<AccountStatus> lockStatusForShare(long memberId, Duration lockTimeout);
}
