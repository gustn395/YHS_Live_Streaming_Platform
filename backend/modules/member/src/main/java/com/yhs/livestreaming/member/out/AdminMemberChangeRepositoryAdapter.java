package com.yhs.livestreaming.member.out;

import com.yhs.livestreaming.member.app.admin.AdminMemberChangeRepository;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberAdminAction;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 관리자 상태·역할 변경 저장(MB-D037). 한 {@link TransactionTemplate} 트랜잭션(같은 JPA EntityManager·JDBC 연결) 안에서
 * {@code set_config('lock_timeout', …, true)} → {@code pg_advisory_xact_lock(ADMIN_CHANGE_LOCK_KEY)} → 요청자·대상 행 id 오름차순
 * {@code SELECT … FOR UPDATE} 순서로 잡는다. 트랜잭션이 새로 시작되고 잠금 조회가 이 트랜잭션의 첫 엔티티 조회라 영속성 컨텍스트에
 * 이전 값이 없다. 상태·역할 UPDATE는 영속성 컨텍스트를 비우므로 {@link #reload}는 DB 값을 다시 읽는다.
 */
@Repository
public class AdminMemberChangeRepositoryAdapter implements AdminMemberChangeRepository {

    /**
     * 관리 변경 고정 키(ASCII "mem_adm" + 0). member 모듈이 소유하고 다른 기능은 이 키를 쓰지 않는다(MB-D037 ②, module.md 2장).
     */
    static final long ADMIN_CHANGE_LOCK_KEY = 0x6D656D5F61646D00L;

    private final MemberJpaRepository members;
    private final MemberAdminActionJpaRepository actions;
    private final TransactionTemplate tx;

    AdminMemberChangeRepositoryAdapter(MemberJpaRepository members, MemberAdminActionJpaRepository actions,
                                       PlatformTransactionManager transactionManager) {
        this.members = members;
        this.actions = actions;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public <T> T withAdminChangeLock(long actorId, long targetId, Duration lockTimeout,
                                     Function<LockedMembers, T> work) {
        if (lockTimeout == null || lockTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("lock timeout은 1ms 이상이어야 한다(0ms는 무기한 대기)");
        }
        return tx.execute(status -> {
            members.setLocalLockTimeout(lockTimeout.toMillis() + "ms");
            members.acquireTransactionAdvisoryLock(ADMIN_CHANGE_LOCK_KEY);
            long first = Math.min(actorId, targetId);
            long second = Math.max(actorId, targetId);
            Optional<Member> firstRow = members.findByIdForUpdate(first);
            Optional<Member> secondRow = first == second ? firstRow : members.findByIdForUpdate(second);
            Optional<Member> actor = actorId == first ? firstRow : secondRow;
            Optional<Member> target = targetId == first ? firstRow : secondRow;
            return work.apply(new LockedMembers(actor, target));
        });
    }

    @Override
    public int updateStatus(long id, AccountStatus from, AccountStatus to, Instant now) {
        return members.updateStatus(id, from, to, now);
    }

    @Override
    public int updateRole(long id, MemberRole from, MemberRole to, Instant now) {
        return members.updateRole(id, from, to, now);
    }

    @Override
    public long countActiveAdminsExcept(long excludedId) {
        return members.countActiveAdminsExcept(excludedId, MemberRole.ADMIN, AccountStatus.ACTIVE);
    }

    @Override
    public void recordAndFlush(MemberAdminAction action) {
        actions.saveAndFlush(action);
    }

    @Override
    public Optional<Member> reload(long id) {
        return members.findById(id);
    }
}
