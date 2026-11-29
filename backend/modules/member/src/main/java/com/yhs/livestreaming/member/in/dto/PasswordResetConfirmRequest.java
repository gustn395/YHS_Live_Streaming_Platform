package com.yhs.livestreaming.member.in.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * 비밀번호 재설정 확정(MB-D034 ③). 토큰은 메일 링크의 URL fragment({@code #token=})에서 읽어 본문으로 보낸다. 형식이 틀린 토큰도
 * 토큰 무효(400 {@code MEMBER_PASSWORD_RESET_TOKEN_INVALID})로 응답한다. {@code toString}에 값을 넣지 않는다.
 */
@Schema(description = "비밀번호 재설정 확정")
public record PasswordResetConfirmRequest(
        @Schema(description = "재설정 링크의 토큰(43자 Base64url)", example = "q3k5Y1mQ8e2Xr9WbVt0LcN4hJ6sAzUoPiK7gD1fE2rT")
        @NotNull
        String token,
        @Schema(description = "새 비밀번호. NFC 기준 10~30자, 아이디·서비스 이름 파생어와 유출 비밀번호는 쓸 수 없다",
                example = "a brand new secret 9")
        @NotNull
        String newPassword) {

    @Override
    public String toString() {
        return "PasswordResetConfirmRequest[token=****, newPassword=****]";
    }
}
