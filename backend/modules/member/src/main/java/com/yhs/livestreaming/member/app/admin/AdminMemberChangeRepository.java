package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberAdminAction;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;

/**
 * 관리자 상태·역할 변경 저장 포트(MB-D037). 구현은 out 패키지의 JPA 어댑터다.
 */
public interface AdminMemberChangeRepository {

    /**
     * 한 DB 트랜잭션·연결에서 {@code SET LOCAL lock_timeout} → 관리 변경 고정 키 advisory lock(트랜잭션 단위) → 요청 관리자·대상
     * 회원 행을 id 오름차순으로 배타 잠금해 DB에서 다시 읽은 값을 {@code work}에 넘긴다. {@code work}가 끝나면 커밋하고, 던지면
     * 롤백한다. 잠금 대기 시간 초과·교착은 {@link org.springframework.dao.PessimisticLockingFailureException}으로 나온다.
     */
    <T> T withAdminChangeLock(long actorId, long targetId, Duration lockTimeout, Function<LockedMembers, T> work);

    /** {@code work} 안에서: 상태가 {@code from}일 때만 바꾼다. */
    int updateStatus(long id, AccountStatus from, AccountStatus to, Instant now);

    /** {@code work} 안에서: 역할이 {@code from}일 때만 바꾼다. */
    int updateRole(long id, MemberRole from, MemberRole to, Instant now);

    /** {@code work} 안에서: {@code excludedId}를 뺀 ACTIVE ADMIN 수. */
    long countActiveAdminsExcept(long excludedId);

    /** {@code work} 안에서: 감사 이력을 저장하고 flush해 DB 오류를 이 자리에서 드러낸다. */
    void recordAndFlush(MemberAdminAction action);

    /** {@code work} 안에서: 변경 뒤 값을 DB에서 다시 읽는다. */
    Optional<Member> reload(long id);

    /** 잠금으로 다시 읽은 요청 관리자와 대상(같은 회원이면 둘이 같은 값). */
    record LockedMembers(Optional<Member> actor, Optional<Member> target) {
    }
}
