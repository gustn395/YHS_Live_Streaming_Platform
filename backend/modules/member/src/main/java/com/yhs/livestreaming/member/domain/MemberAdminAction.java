package com.yhs.livestreaming.member.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/**
 * 관리자 감사 이력 한 건(MB-D037 ⑤, docs/member/CONTEXT.md "감사 이력"). 추가만 하고 바꾸거나 지우지 않는다. 스키마는 Flyway
 * {@code V20261129_1__member_admin_actions.sql}이 원본이다. 사유는 로그·{@code toString}에 내보내지 않는다.
 */
@Entity
@Table(name = "member_admin_actions")
public class MemberAdminAction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "target_member_id", nullable = false)
    private long targetMemberId;

    @Column(name = "actor_member_id", nullable = false)
    private long actorMemberId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", length = 20, nullable = false)
    private AdminActionType action;

    @Column(name = "before_value", length = 20, nullable = false)
    private String beforeValue;

    @Column(name = "after_value", length = 20, nullable = false)
    private String afterValue;

    @Column(name = "reason", length = 200, nullable = false)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected MemberAdminAction() {
    }

    public MemberAdminAction(long targetMemberId, long actorMemberId, AdminActionType action, String beforeValue,
                             String afterValue, String reason, Instant createdAt) {
        this.targetMemberId = targetMemberId;
        this.actorMemberId = actorMemberId;
        this.action = Objects.requireNonNull(action);
        this.beforeValue = Objects.requireNonNull(beforeValue);
        this.afterValue = Objects.requireNonNull(afterValue);
        this.reason = Objects.requireNonNull(reason);
        this.createdAt = Objects.requireNonNull(createdAt);
    }

    public Long getId() {
        return id;
    }

    public long getTargetMemberId() {
        return targetMemberId;
    }

    public long getActorMemberId() {
        return actorMemberId;
    }

    public AdminActionType getAction() {
        return action;
    }

    public String getBeforeValue() {
        return beforeValue;
    }

    public String getAfterValue() {
        return afterValue;
    }

    public String getReason() {
        return reason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "MemberAdminAction[id=" + id + ", target=" + targetMemberId + ", actor=" + actorMemberId + ", action="
                + action + ", " + beforeValue + "->" + afterValue + "]";
    }
}
