package com.yhs.livestreaming.member.in.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 비밀번호 변경 요청(MB-D033). 비밀번호는 Trim·정규화하지 않고 받는다(MB-D004). 새 비밀번호 정책(MB-D026·MB-D005)은 username이
 * 필요해 서비스가 검사하고, 위반은 400 {@code errors[]}(필드 {@code newPassword})다. {@code toString}에 값을 넣지 않는다.
 */
@Schema(description = "비밀번호 변경 요청")
public record PasswordChangeRequest(
        @Schema(description = "현재 비밀번호", example = "correct horse battery staple")
        @NotNull
        String currentPassword,
        @Schema(description = "새 비밀번호. NFC 기준 10~30자, 아이디·서비스 이름 파생어와 유출 비밀번호는 쓸 수 없다",
                example = "a brand new secret 9")
        @NotNull
        String newPassword) {

    @Override
    public String toString() {
        return "PasswordChangeRequest[currentPassword=****, newPassword=****]";
    }
}
