package com.yhs.livestreaming.member.in.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 비밀번호 재설정 요청(MB-D034 ①). 이메일만 받는다. 계정 존재 여부와 관계없이 응답은 같다. */
@Schema(description = "비밀번호 재설정 요청")
public record PasswordResetRequest(
        @Schema(description = "가입한 이메일", example = "tester01@example.com")
        @NotBlank
        @Email
        @Size(max = 255)
        String email) {

    @Override
    public String toString() {
        return "PasswordResetRequest[email=****]";
    }
}
