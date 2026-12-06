package com.yhs.livestreaming.member.app.profile;

import com.yhs.livestreaming.member.app.admin.MemberAdminProperties;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberStatusLockApi;
import java.time.Duration;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link MemberStatusLockApi} 구현(MB-D049). 호출자 트랜잭션에 합류해(MANDATORY) 잠금이 호출자 커밋·롤백까지 유지되게 한다.
 * 잠금 대기 상한은 관리자 변경·탈퇴와 같은 {@code member.admin.lock-timeout}이다(MB-D037). member 내부에만 두고 다른 모듈에는
 * 인터페이스로만 보인다(G-D015).
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class MemberStatusLockService implements MemberStatusLockApi {

    private final MemberStatusLockStore members;
    private final Duration lockTimeout;

    MemberStatusLockService(MemberStatusLockStore members, MemberAdminProperties properties) {
        this.members = members;
        this.lockTimeout = properties.lockTimeout();
    }

    @Override
    public Optional<MemberAccountStatus> lockStatusForShare(long memberId) {
        return members.lockStatusForShare(memberId, lockTimeout).map(MemberQueryService::toPublic);
    }
}
