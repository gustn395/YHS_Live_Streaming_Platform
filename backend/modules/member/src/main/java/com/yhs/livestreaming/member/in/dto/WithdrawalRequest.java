package com.yhs.livestreaming.member.in.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/**
 * 회원 탈퇴 요청(MB-D045 ②, MB-D046). LOCAL 회원은 현재 비밀번호를, GOOGLE 회원은 메일로 받은 탈퇴 인증 번호를 하나만 보낸다.
 * 비밀번호는 Trim·정규화하지 않고 받는다(MB-D004). {@code toString}에 값을 넣지 않는다. 화면이 확인한 회원의 memberId를 함께
 * 보낸다(MB-D048 ②, JSON 정수 리터럴만).
 */
@Schema(description = "회원 탈퇴 요청. password와 otp 중 하나만 보낸다")
public record WithdrawalRequest(
        @Schema(description = "현재 비밀번호(LOCAL 회원)", example = "correct horse battery staple")
        String password,
        @Schema(description = "메일로 받은 4자리 탈퇴 인증 번호(GOOGLE 회원)", example = "0420")
        @Pattern(regexp = "^[0-9]{4}$", message = "인증 번호는 숫자 4자리입니다.")
        String otp,
        @Schema(description = "화면이 확인한 회원 ID(로그인한 회원과 같아야 한다, MB-D048)", example = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive
        Long expectedMemberId) {

    @JsonCreator
    static WithdrawalRequest fromJson(@JsonProperty("password") String password, @JsonProperty("otp") String otp,
                                      @JsonProperty("expectedMemberId") Object expectedMemberId) {
        return new WithdrawalRequest(password, otp, ExpectedMemberRequest.strictLong(expectedMemberId));
    }

    @JsonIgnore
    @Schema(hidden = true)
    @AssertTrue(message = "비밀번호와 인증 번호 중 하나만 입력해 주세요.")
    public boolean isExactlyOneProof() {
        return (password == null) != (otp == null);
    }

    @Override
    public String toString() {
        return "WithdrawalRequest[password=****, otp=****, expectedMemberId=" + expectedMemberId + "]";
    }
}
