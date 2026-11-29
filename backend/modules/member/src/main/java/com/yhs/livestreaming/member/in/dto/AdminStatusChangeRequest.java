package com.yhs.livestreaming.member.in.dto;

import com.yhs.livestreaming.member.domain.AccountStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 회원 정지·해제 요청(MB-D036 ④). 사유는 필수 1~200자이고 감사 이력에 남으며 로그에는 남기지 않는다. */
@Schema(description = "회원 정지(ACTIVE→DISABLED)·해제(DISABLED→ACTIVE) 요청")
public record AdminStatusChangeRequest(
        @Schema(description = "바꿀 계정 상태: DISABLED(정지) 또는 ACTIVE(해제)", example = "DISABLED")
        @NotNull AccountStatus status,
        @Schema(description = "사유(필수, 1~200자). 감사 이력에 남는다", example = "운영 정책 위반")
        @NotBlank @Size(max = 200) String reason) {

    @Override
    public String toString() {
        return "AdminStatusChangeRequest[status=" + status + "]";
    }
}
