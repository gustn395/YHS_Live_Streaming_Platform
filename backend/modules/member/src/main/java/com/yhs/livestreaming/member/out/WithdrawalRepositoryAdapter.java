package com.yhs.livestreaming.member.out;

import com.yhs.livestreaming.member.app.withdrawal.WithdrawalRepository;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 회원 탈퇴 저장(MB-D045 ③④). 한 {@link TransactionTemplate} 트랜잭션(같은 JPA EntityManager·JDBC 연결) 안에서
 * {@code set_config('lock_timeout', …, true)} → 관리 변경 고정 키 advisory lock(MB-D037) → 그 회원의 OAuth 연결 행
 * {@code FOR UPDATE} → 회원 행 {@code FOR UPDATE} 순서로 잡는다. 연결 행을 회원 행보다 먼저 잠가 GOOGLE 활성화·이메일 갱신
 * ({@code GoogleAccountRepositoryAdapter}의 연결 행 → 회원 행)과 순서를 맞춘다. 트랜잭션이 새로 시작되고 잠금 조회가 첫 엔티티
 * 조회라 영속성 컨텍스트에 이전 값이 없다.
 */
@Repository
public class WithdrawalRepositoryAdapter implements WithdrawalRepository {

    /** 익명화한 닉네임 고정 표시값(MB-D045 ③). */
    static final String WITHDRAWN_NICKNAME = "탈퇴한 회원";

    private final MemberJpaRepository members;
    private final OAuthAccountJpaRepository links;
    private final TransactionTemplate tx;

    WithdrawalRepositoryAdapter(MemberJpaRepository members, OAuthAccountJpaRepository links,
                                PlatformTransactionManager transactionManager) {
        this.members = members;
        this.links = links;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public <T> T withWithdrawalLock(long memberId, Duration lockTimeout, Function<Optional<Member>, T> work) {
        if (lockTimeout == null || lockTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("lock timeout은 1ms 이상이어야 한다(0ms는 무기한 대기)");
        }
        return tx.execute(status -> {
            members.setLocalLockTimeout(lockTimeout.toMillis() + "ms");
            members.acquireTransactionAdvisoryLock(AdminMemberChangeRepositoryAdapter.ADMIN_CHANGE_LOCK_KEY);
            links.lockIdsOfMember(memberId);
            return work.apply(members.findByIdForUpdate(memberId));
        });
    }

    @Override
    public long countActiveAdminsExcept(long excludedId) {
        return members.countActiveAdminsExcept(excludedId, MemberRole.ADMIN, AccountStatus.ACTIVE);
    }

    @Override
    public int anonymize(long memberId, Instant now) {
        return members.anonymizeActive(memberId, WITHDRAWN_NICKNAME, now);
    }

    @Override
    public int deleteLinks(long memberId) {
        return links.deleteAllOfMember(memberId);
    }
}
