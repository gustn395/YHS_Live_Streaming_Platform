package com.yhs.livestreaming.member.in.dto;

import com.yhs.livestreaming.member.app.admin.AdminMemberView;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.MemberRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * 관리자 회원 응답(MB-D036 ⑤). 목록·단건이 같은 필드를 쓴다. 비밀번호 해시·OAuth sub·인증 토큰·OTP·세션 정보는 담지 않는다.
 * 이메일 전체가 들어 있으므로 ADMIN 전용 API에서만 쓰고 로그에 남기지 않는다.
 */
@Schema(description = "관리자가 보는 회원 정보")
public record AdminMemberResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "회원 ID", example = "1") long memberId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "계정 유형", example = "LOCAL") AccountType accountType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "로그인 아이디. GOOGLE 회원은 null", example = "tester01", nullable = true) String username,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이메일", example = "tester@example.com") String email,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이메일 확인 여부", example = "true") boolean emailVerified,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "닉네임", example = "테스터") String nickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "회원 역할", example = "USER") MemberRole role,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "계정 상태", example = "ACTIVE") AccountStatus accountStatus,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "가입 시각(UTC)", example = "2026-11-29T08:00:00Z") Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "마지막 변경 시각(UTC)", example = "2026-11-29T08:00:00Z") Instant updatedAt) {

    public static AdminMemberResponse from(AdminMemberView view) {
        return new AdminMemberResponse(view.memberId(), view.accountType(), view.username(), view.email(),
                view.emailVerified(), view.nickname(), view.role(), view.accountStatus(), view.createdAt(),
                view.updatedAt());
    }

    @Override
    public String toString() {
        return "AdminMemberResponse[memberId=" + memberId + ", role=" + role + ", accountStatus=" + accountStatus + "]";
    }
}
