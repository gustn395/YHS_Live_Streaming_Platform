package com.yhs.livestreaming.member.in.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 탈퇴 인증 번호 발송 응답(MB-D046 ①): 만료 시각만 담는다. */
@Schema(description = "탈퇴 인증 번호 발송됨")
public record WithdrawalOtpResponse(@Schema(requiredMode = Schema.RequiredMode.REQUIRED,
        description = "인증 번호 만료 시각(UTC)") Instant otpExpiresAt) {
}
