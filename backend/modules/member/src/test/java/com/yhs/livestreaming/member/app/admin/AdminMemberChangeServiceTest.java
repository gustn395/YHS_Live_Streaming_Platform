package com.yhs.livestreaming.member.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker.Scope;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AdminActionType;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberAdminAction;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionSystemException;

/**
 * MB-T086~MB-T090·MB-T092~MB-T094의 판단 순서와 오류 시점 구분(MB-D036 ④, MB-D037). 실제 잠금·동시성은
 * {@code AdminMemberLockPersistenceTest}가 확인한다.
 */
class AdminMemberChangeServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-29T08:00:00Z");
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final String REASON = "운영 정책 위반";

    private final FakeAdminMembers members = new FakeAdminMembers();
    private final FakeRevoker revoker = new FakeRevoker();
    private final AdminMemberChangeService service =
            new AdminMemberChangeService(members, revoker, TIMEOUT, Clock.fixed(NOW, ZoneOffset.UTC));

    private static Member member(long id, MemberRole role, AccountStatus status) {
        Member member = Member.registerLocal("user" + id, "hash", "user" + id + "@example.com", "닉네임");
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "role", role);
        ReflectionTestUtils.setField(member, "accountStatus", status);
        ReflectionTestUtils.setField(member, "createdAt", Instant.parse("2026-11-01T00:00:00Z"));
        ReflectionTestUtils.setField(member, "updatedAt", Instant.parse("2026-11-01T00:00:00Z"));
        return member;
    }

    private static void assertCode(Throwable thrown, Object code) {
        assertThat(thrown).isInstanceOf(BusinessException.class);
        assertThat(((BusinessException) thrown).errorCode()).isEqualTo(code);
    }

    @Test
    void disablesAnActiveMemberRecordsTheActionAndRevokesWithTheDisableScope() { // MB-T086
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));

        AdminMemberView view = service.changeStatus(1, 2, AccountStatus.DISABLED, REASON);

        assertThat(view.accountStatus()).isEqualTo(AccountStatus.DISABLED);
        assertThat(members.rows.get(2L).getAccountStatus()).isEqualTo(AccountStatus.DISABLED);
        assertThat(members.actions).singleElement().satisfies(action -> {
            assertThat(action.getTargetMemberId()).isEqualTo(2);
            assertThat(action.getActorMemberId()).isEqualTo(1);
            assertThat(action.getAction()).isEqualTo(AdminActionType.STATUS_CHANGE);
            assertThat(action.getBeforeValue()).isEqualTo("ACTIVE");
            assertThat(action.getAfterValue()).isEqualTo("DISABLED");
            assertThat(action.getReason()).isEqualTo(REASON);
            assertThat(action.getCreatedAt()).isEqualTo(NOW);
        });
        assertThat(revoker.calls).containsExactly("2:DISABLE");
        assertThat(members.lockTimeout).isEqualTo(TIMEOUT);
        assertThat(members.locked).containsExactly(1L, 2L);
    }

    @Test
    void enablesADisabledMemberWithTheEnableScope() { // MB-T087
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.DISABLED));

        AdminMemberView view = service.changeStatus(1, 2, AccountStatus.ACTIVE, REASON);

        assertThat(view.accountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(members.actions.get(0).getBeforeValue()).isEqualTo("DISABLED");
        assertThat(revoker.calls).containsExactly("2:ENABLE");
    }

    @Test
    void changesTheRoleOfActiveOrDisabledMembersWithTheRoleScope() { // MB-T088
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));
        members.put(member(3, MemberRole.USER, AccountStatus.DISABLED));

        assertThat(service.changeRole(1, 2, MemberRole.ADMIN, REASON).role()).isEqualTo(MemberRole.ADMIN);
        assertThat(service.changeRole(1, 3, MemberRole.ADMIN, REASON).role()).isEqualTo(MemberRole.ADMIN);

        assertThat(members.actions).extracting(MemberAdminAction::getAction)
                .containsExactly(AdminActionType.ROLE_CHANGE, AdminActionType.ROLE_CHANGE);
        assertThat(members.actions.get(0).getBeforeValue()).isEqualTo("USER");
        assertThat(members.actions.get(0).getAfterValue()).isEqualTo("ADMIN");
        assertThat(revoker.calls).containsExactly("2:ROLE", "3:ROLE");
    }

    @Test
    void pendingTargetsAndSameValuesAreRejectedWithoutAnyChange() { // MB-T089
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.PENDING));
        members.put(member(3, MemberRole.USER, AccountStatus.ACTIVE));

        assertCode(catchThrown(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON)),
                MemberErrorCode.ADMIN_TRANSITION_NOT_ALLOWED);
        assertCode(catchThrown(() -> service.changeRole(1, 2, MemberRole.ADMIN, REASON)),
                MemberErrorCode.ADMIN_TRANSITION_NOT_ALLOWED);
        assertCode(catchThrown(() -> service.changeStatus(1, 3, AccountStatus.ACTIVE, REASON)),
                MemberErrorCode.ADMIN_TRANSITION_NOT_ALLOWED);
        assertCode(catchThrown(() -> service.changeRole(1, 3, MemberRole.USER, REASON)),
                MemberErrorCode.ADMIN_TRANSITION_NOT_ALLOWED);
        assertCode(catchThrown(() -> service.changeStatus(1, 3, AccountStatus.PENDING, REASON)),
                MemberErrorCode.ADMIN_TRANSITION_NOT_ALLOWED);

        assertThat(members.actions).isEmpty();
        assertThat(revoker.calls).isEmpty();
        assertThat(members.rows.get(3L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void missingTargetIsNotFound() { // MB-T089
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));

        assertCode(catchThrown(() -> service.changeStatus(1, 99, AccountStatus.DISABLED, REASON)),
                MemberErrorCode.MEMBER_NOT_FOUND);
        assertThat(revoker.calls).isEmpty();
    }

    @Test
    void adminsCannotDisableOrDemoteThemselves() { // MB-T090
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.ADMIN, AccountStatus.ACTIVE));

        assertCode(catchThrown(() -> service.changeStatus(1, 1, AccountStatus.DISABLED, REASON)),
                MemberErrorCode.ADMIN_SELF_CHANGE_FORBIDDEN);
        assertCode(catchThrown(() -> service.changeRole(1, 1, MemberRole.USER, REASON)),
                MemberErrorCode.ADMIN_SELF_CHANGE_FORBIDDEN);
        assertThat(members.actions).isEmpty();
        assertThat(revoker.calls).isEmpty();
    }

    @Test
    void anotherActiveAdminAllowsDisablingOrDemotingAnAdmin() { // MB-T090
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(3, MemberRole.ADMIN, AccountStatus.ACTIVE));

        service.changeRole(1, 2, MemberRole.USER, REASON);
        service.changeStatus(1, 3, AccountStatus.DISABLED, REASON);

        assertThat(members.countedExcluding).containsExactly(2L, 3L);
        assertThat(revoker.calls).containsExactly("2:ROLE", "3:DISABLE");
    }

    @Test
    void theLastActiveAdminIsProtected() { // MB-T090
        // 실제 데이터에서는 요청자가 잠금 안에서 ACTIVE ADMIN으로 다시 확인되므로 "대상을 빼면 0명"이 되지 않는다(자기 자신 금지와
        // 요청자 재확인이 먼저 막는다). 이 보호는 그 전제가 깨진 데이터에 대한 심층 방어라 대역의 집계로 확인한다.
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.countOverride = 0L;

        assertCode(catchThrown(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON)),
                MemberErrorCode.LAST_ADMIN_PROTECTED);
        assertCode(catchThrown(() -> service.changeRole(1, 2, MemberRole.USER, REASON)),
                MemberErrorCode.LAST_ADMIN_PROTECTED);
        assertThat(members.rows.get(2L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(members.rows.get(2L).getRole()).isEqualTo(MemberRole.ADMIN);
        assertThat(members.actions).isEmpty();
        assertThat(revoker.calls).isEmpty();
    }

    @Test
    void lastAdminProtectionDoesNotApplyToNonAdminTargetsOrNonRemovingChanges() { // MB-T090
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));
        members.countOverride = 0L;

        service.changeStatus(1, 2, AccountStatus.DISABLED, REASON);

        assertThat(members.countedExcluding).isEmpty();
    }

    @Test
    void requesterIsRecheckedUnderTheLock() { // MB-T092
        members.put(member(1, MemberRole.USER, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.ADMIN, AccountStatus.DISABLED));
        members.put(member(3, MemberRole.USER, AccountStatus.ACTIVE));

        assertCode(catchThrown(() -> service.changeStatus(1, 3, AccountStatus.DISABLED, REASON)),
                CommonErrorCode.ACCESS_DENIED);
        assertCode(catchThrown(() -> service.changeStatus(2, 3, AccountStatus.DISABLED, REASON)),
                CommonErrorCode.ACCESS_DENIED);
        assertCode(catchThrown(() -> service.changeStatus(99, 3, AccountStatus.DISABLED, REASON)),
                CommonErrorCode.ACCESS_DENIED);
        assertThat(members.rows.get(3L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(members.actions).isEmpty();
        assertThat(revoker.calls).isEmpty();
    }

    @Test
    void lockFailuresBeforeRedisAreConflicts() { // MB-T093: 55P03·40P01은 Redis 전이면 409
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));

        members.lockFailure = new CannotAcquireLockException("lock timeout");
        assertCode(catchThrown(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON)),
                MemberErrorCode.ADMIN_CHANGE_CONFLICT);

        members.lockFailure = null;
        members.updateFailure = new PessimisticLockingFailureException("deadlock");
        assertCode(catchThrown(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON)),
                MemberErrorCode.ADMIN_CHANGE_CONFLICT);

        assertThat(revoker.calls).isEmpty();
        assertThat(members.rows.get(2L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void auditFailureHappensBeforeRedis() { // MB-T094: 감사 이력 오류면 Redis를 바꾸지 않음
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));
        members.recordFailure = new DataIntegrityViolationException("audit");

        assertThatThrownBy(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON))
                .isSameAs(members.recordFailure);
        assertThat(revoker.calls).isEmpty();
        assertThat(members.rows.get(2L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void redisFailureRollsBackTheMemberAndTheAudit() { // MB-T094: 503, 회원·감사 이력 롤백
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));
        revoker.failure = new LoginSessionStoreUnavailableException("down", null);

        assertThatThrownBy(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON))
                .isSameAs(revoker.failure);
        assertThat(members.rows.get(2L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(members.actions).isEmpty();
    }

    @Test
    void failuresAfterRedisAreNotReportedAsConflicts() { // MB-D037 ①③: Redis 뒤 DB 실패·커밋 미확인은 500
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));

        members.commitFailure = new PessimisticLockingFailureException("after redis");
        Throwable lockAfterRedis = catchThrown(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON));
        assertThat(lockAfterRedis).isNotInstanceOf(BusinessException.class);

        members.commitFailure = new TransactionSystemException("commit");
        Throwable commit = catchThrown(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON));
        assertThat(commit).isNotInstanceOf(BusinessException.class);

        assertThat(revoker.calls).containsExactly("2:DISABLE", "2:DISABLE");
    }

    @Test
    void theChangedMemberIsReadBackBeforeRedis() { // S6: Redis 뒤에는 DB 작업을 두지 않는다(MB-D037 ①)
        members.put(member(1, MemberRole.ADMIN, AccountStatus.ACTIVE));
        members.put(member(2, MemberRole.USER, AccountStatus.ACTIVE));
        members.reloadFailure = new org.springframework.dao.QueryTimeoutException("reload");

        assertThatThrownBy(() -> service.changeStatus(1, 2, AccountStatus.DISABLED, REASON))
                .isSameAs(members.reloadFailure);
        assertThat(revoker.calls).isEmpty();
        assertThat(members.rows.get(2L).getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    private static Throwable catchThrown(Runnable action) {
        try {
            action.run();
        } catch (Throwable thrown) {
            return thrown;
        }
        throw new AssertionError("예외가 나지 않았다");
    }

    /** 트랜잭션 대역: work가 던지거나 커밋 실패를 흉내 내면 회원 행·감사 이력을 이전 값으로 되돌린다. */
    static final class FakeAdminMembers implements AdminMemberChangeRepository {

        final Map<Long, Member> rows = new HashMap<>();
        final List<MemberAdminAction> actions = new ArrayList<>();
        final List<Long> locked = new ArrayList<>();
        final List<Long> countedExcluding = new ArrayList<>();
        Duration lockTimeout;
        RuntimeException lockFailure;
        RuntimeException updateFailure;
        RuntimeException recordFailure;
        RuntimeException commitFailure;
        RuntimeException reloadFailure;
        Long countOverride;

        void put(Member member) {
            rows.put(member.getId(), member);
        }

        @Override
        public <T> T withAdminChangeLock(long actorId, long targetId, Duration lockTimeout,
                                         Function<LockedMembers, T> work) {
            this.lockTimeout = lockTimeout;
            if (lockFailure != null) {
                throw lockFailure;
            }
            locked.clear();
            locked.add(Math.min(actorId, targetId));
            if (actorId != targetId) {
                locked.add(Math.max(actorId, targetId));
            }
            Map<Long, Object[]> snapshot = new HashMap<>();
            rows.forEach((id, m) -> snapshot.put(id, new Object[] {m.getAccountStatus(), m.getRole()}));
            int actionCount = actions.size();
            try {
                LockedMembers lockedMembers = new LockedMembers(Optional.ofNullable(rows.get(actorId)),
                        Optional.ofNullable(rows.get(targetId)));
                T result = work.apply(lockedMembers);
                if (commitFailure != null) {
                    throw commitFailure;
                }
                return result;
            } catch (RuntimeException ex) {
                snapshot.forEach((id, values) -> {
                    ReflectionTestUtils.setField(rows.get(id), "accountStatus", values[0]);
                    ReflectionTestUtils.setField(rows.get(id), "role", values[1]);
                });
                while (actions.size() > actionCount) {
                    actions.remove(actions.size() - 1);
                }
                throw ex;
            }
        }

        @Override
        public int updateStatus(long id, AccountStatus from, AccountStatus to, Instant now) {
            if (updateFailure != null) {
                throw updateFailure;
            }
            Member member = rows.get(id);
            if (member == null || member.getAccountStatus() != from) {
                return 0;
            }
            ReflectionTestUtils.setField(member, "accountStatus", to);
            return 1;
        }

        @Override
        public int updateRole(long id, MemberRole from, MemberRole to, Instant now) {
            if (updateFailure != null) {
                throw updateFailure;
            }
            Member member = rows.get(id);
            if (member == null || member.getRole() != from) {
                return 0;
            }
            ReflectionTestUtils.setField(member, "role", to);
            return 1;
        }

        @Override
        public long countActiveAdminsExcept(long excludedId) {
            countedExcluding.add(excludedId);
            if (countOverride != null) {
                return countOverride;
            }
            return rows.values().stream().filter(m -> m.getId() != excludedId && m.getRole() == MemberRole.ADMIN
                    && m.getAccountStatus() == AccountStatus.ACTIVE).count();
        }

        @Override
        public void recordAndFlush(MemberAdminAction action) {
            if (recordFailure != null) {
                throw recordFailure;
            }
            actions.add(action);
        }

        @Override
        public Optional<Member> reload(long id) {
            if (reloadFailure != null) {
                throw reloadFailure;
            }
            return Optional.ofNullable(rows.get(id));
        }
    }

    static final class FakeRevoker implements MemberAuthStateRevoker {

        final List<String> calls = new ArrayList<>();
        RuntimeException failure;

        @Override
        public void revoke(long memberId, Scope scope) {
            calls.add(memberId + ":" + scope);
            if (failure != null) {
                throw failure;
            }
        }
    }
}
