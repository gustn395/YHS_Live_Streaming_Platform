package com.yhs.livestreaming.member.in.dto;

import com.yhs.livestreaming.member.domain.MemberRole;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 회원 역할 변경 요청(MB-D036 ④). 사유는 필수 1~200자이고 감사 이력에 남으며 로그에는 남기지 않는다. */
@Schema(description = "회원 역할 변경 요청(대상은 ACTIVE·DISABLED 회원)")
public record AdminRoleChangeRequest(
        @Schema(description = "바꿀 역할: USER 또는 ADMIN", example = "ADMIN") @NotNull MemberRole role,
        @Schema(description = "사유(필수, 1~200자). 감사 이력에 남는다", example = "운영 담당 지정")
        @NotBlank @Size(max = 200) String reason) {

    @Override
    public String toString() {
        return "AdminRoleChangeRequest[role=" + role + "]";
    }
}
