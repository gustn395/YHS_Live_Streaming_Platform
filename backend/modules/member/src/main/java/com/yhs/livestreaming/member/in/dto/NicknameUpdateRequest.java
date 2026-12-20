package com.yhs.livestreaming.member.in.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/**
 * 닉네임 수정 요청(MB-D028). 규칙은 회원가입과 같다(MB-D008): 앞뒤 공백 제거 뒤 2~20자(code point), 제어·서식 문자 금지,
 * 중복 허용. 닉네임 밖의 필드(username·email 등)는 받지 않는다. 화면이 확인한 회원의 memberId를 함께 보낸다(MB-D055,
 * MB-D048 ②와 같이 JSON 정수 리터럴만).
 */
@Schema(description = "닉네임 수정 요청")
public record NicknameUpdateRequest(
        @Schema(description = "새 닉네임. 2~20자(code point), 중복 허용, 제어·서식 문자 금지", example = "새 닉네임")
        @NotBlank
        @Pattern(regexp = NicknameFormat.REGEXP, message = NicknameFormat.MESSAGE)
        String nickname,
        @Schema(description = "화면이 확인한 회원 ID(로그인한 회원과 같아야 한다, MB-D055)", example = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive
        Long expectedMemberId) {

    public NicknameUpdateRequest {
        nickname = nickname == null ? null : nickname.strip();
    }

    @JsonCreator
    static NicknameUpdateRequest fromJson(@JsonProperty("nickname") String nickname,
                                          @JsonProperty("expectedMemberId") Object expectedMemberId) {
        return new NicknameUpdateRequest(nickname, ExpectedMemberRequest.strictLong(expectedMemberId));
    }
}
