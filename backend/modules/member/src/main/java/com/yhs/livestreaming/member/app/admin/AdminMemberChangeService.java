package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ErrorCode;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.admin.AdminMemberChangeRepository.LockedMembers;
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
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.dao.PessimisticLockingFailureException;

/**
 * 관리자 상태·역할 변경(MB-D036 ④, MB-D037, MB-D038).
 *
 * <p>한 트랜잭션에서: lock_timeout → advisory lock → 요청자·대상 행 잠금(저장소) → 요청자 ACTIVE·ADMIN 재확인(403) → 대상 없음(404)
 * → 자기 자신 정지·강등(409) → 전이 확인(409) → 마지막 ACTIVE ADMIN(409) → 조건부 UPDATE → 감사 이력 INSERT·flush → 변경 뒤 값
 * 다시 읽기 → Redis 정리 Lua → 커밋. 오류 시점: Redis 호출 전의 잠금 대기 초과·교착은 409 {@code MEMBER_ADMIN_CHANGE_CONFLICT}, Redis 실패·결과 미확인은
 * 롤백 뒤 503(예외 그대로), Redis 호출 뒤의 DB 실패·커밋 결과 미확인은 500(예외 그대로, 이미 폐기된 세션은 되돌리지 않음).
 * 사유는 로그·예외 메시지에 넣지 않는다.
 */
public class AdminMemberChangeService {

    private final AdminMemberChangeRepository members;
    private final MemberAuthStateRevoker revoker;
    private final Duration lockTimeout;
    private final Clock clock;

    public AdminMemberChangeService(AdminMemberChangeRepository members, MemberAuthStateRevoker revoker,
                                    Duration lockTimeout, Clock clock) {
        this.members = members;
        this.revoker = revoker;
        this.lockTimeout = lockTimeout;
        this.clock = clock;
    }

    public AdminMemberView changeStatus(long actorId, long targetId, AccountStatus to, String reason) {
        return change(actorId, targetId, reason, new Change() {
            @Override
            public boolean removesAdmin() {
                return to == AccountStatus.DISABLED;
            }

            @Override
            public boolean allowed(Member target) {
                AccountStatus from = target.getAccountStatus();
                return (from == AccountStatus.ACTIVE && to == AccountStatus.DISABLED)
                        || (from == AccountStatus.DISABLED && to == AccountStatus.ACTIVE);
            }

            @Override
            public String before(Member target) {
                return target.getAccountStatus().name();
            }

            @Override
            public String after() {
                return to.name();
            }

            @Override
            public int apply(Member target, Instant now) {
                return members.updateStatus(target.getId(), target.getAccountStatus(), to, now);
            }

            @Override
            public AdminActionType type() {
                return AdminActionType.STATUS_CHANGE;
            }

            @Override
            public Scope scope() {
                return to == AccountStatus.DISABLED ? Scope.DISABLE : Scope.ENABLE;
            }
        });
    }

    public AdminMemberView changeRole(long actorId, long targetId, MemberRole to, String reason) {
        return change(actorId, targetId, reason, new Change() {
            @Override
            public boolean removesAdmin() {
                return to != MemberRole.ADMIN;
            }

            @Override
            public boolean allowed(Member target) {
                AccountStatus status = target.getAccountStatus();
                return (status == AccountStatus.ACTIVE || status == AccountStatus.DISABLED) && target.getRole() != to;
            }

            @Override
            public String before(Member target) {
                return target.getRole().name();
            }

            @Override
            public String after() {
                return to.name();
            }

            @Override
            public int apply(Member target, Instant now) {
                return members.updateRole(target.getId(), target.getRole(), to, now);
            }

            @Override
            public AdminActionType type() {
                return AdminActionType.ROLE_CHANGE;
            }

            @Override
            public Scope scope() {
                return Scope.ROLE;
            }
        });
    }

    private AdminMemberView change(long actorId, long targetId, String reason, Change change) {
        AtomicBoolean redisCalled = new AtomicBoolean();
        try {
            return members.withAdminChangeLock(actorId, targetId, lockTimeout,
                    locked -> changeLocked(actorId, targetId, reason, change, locked, redisCalled));
        } catch (PessimisticLockingFailureException ex) {
            if (redisCalled.get()) {
                throw ex; // Redis 뒤의 DB 실패는 경합이 아니다: 500(세션은 이미 폐기됐을 수 있다)
            }
            throw rejected(MemberErrorCode.ADMIN_CHANGE_CONFLICT);
        }
    }

    private AdminMemberView changeLocked(long actorId, long targetId, String reason, Change change,
                                         LockedMembers locked, AtomicBoolean redisCalled) {
        Member actor = locked.actor().orElse(null);
        if (actor == null || actor.getAccountStatus() != AccountStatus.ACTIVE || actor.getRole() != MemberRole.ADMIN) {
            throw rejected(CommonErrorCode.ACCESS_DENIED);
        }
        Member target = locked.target().orElseThrow(() -> rejected(MemberErrorCode.MEMBER_NOT_FOUND));
        if (actorId == targetId && change.removesAdmin()) {
            throw rejected(MemberErrorCode.ADMIN_SELF_CHANGE_FORBIDDEN);
        }
        if (!change.allowed(target)) {
            throw rejected(MemberErrorCode.ADMIN_TRANSITION_NOT_ALLOWED);
        }
        if (target.getRole() == MemberRole.ADMIN && target.getAccountStatus() == AccountStatus.ACTIVE
                && change.removesAdmin() && members.countActiveAdminsExcept(targetId) < 1) {
            throw rejected(MemberErrorCode.LAST_ADMIN_PROTECTED);
        }
        Instant now = clock.instant();
        String before = change.before(target);
        if (change.apply(target, now) != 1) {
            // 잠금을 쥔 행이므로 생기지 않는다. 생기면 아무것도 바꾸지 않고 롤백한다
            throw new IllegalStateException("잠금을 쥔 회원 행을 바꾸지 못했다");
        }
        members.recordAndFlush(new MemberAdminAction(targetId, actorId, change.type(), before, change.after(), reason,
                now));
        // 응답 값은 Redis 전에 다시 읽는다: Redis 뒤에는 커밋만 남겨 "세션은 폐기됐는데 DB는 롤백"되는 구간을 줄인다(S6)
        AdminMemberView changed = AdminMemberView.of(members.reload(targetId)
                .orElseThrow(() -> new IllegalStateException("변경한 회원을 다시 읽지 못했다")));
        redisCalled.set(true);
        revoker.revoke(targetId, change.scope());
        return changed;
    }

    private static BusinessException rejected(ErrorCode code) {
        return new BusinessException(code, detailOf(code));
    }

    private static String detailOf(ErrorCode code) {
        if (code instanceof MemberErrorCode memberCode) {
            return memberCode.detail();
        }
        return "접근 권한이 없습니다."; // global 403 문구와 같다(GlobalExceptionHandler)
    }

    private interface Change {

        /** 이 변경이 대상의 ACTIVE ADMIN 지위를 없애는가(정지·강등). */
        boolean removesAdmin();

        boolean allowed(Member target);

        String before(Member target);

        String after();

        int apply(Member target, Instant now);

        AdminActionType type();

        Scope scope();
    }
}
