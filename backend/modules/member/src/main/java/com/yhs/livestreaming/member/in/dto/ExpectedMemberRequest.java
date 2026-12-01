package com.yhs.livestreaming.member.in.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 모든 기기 로그아웃·탈퇴 인증 번호 발급 요청(MB-D048 ②). 화면이 확인한 회원의 memberId를 싣는다. */
@Schema(description = "예상 회원 확인 요청")
public record ExpectedMemberRequest(
        @Schema(description = "화면이 확인한 회원 ID(로그인한 회원과 같아야 한다)", example = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive
        Long expectedMemberId) {

    @JsonCreator
    static ExpectedMemberRequest fromJson(@JsonProperty("expectedMemberId") Object expectedMemberId) {
        return new ExpectedMemberRequest(strictLong(expectedMemberId));
    }

    /**
     * JSON 정수 리터럴만 받는다(MB-D048 ②). 기본 역직렬화는 {@code "1"}·{@code 1.0}·{@code 1e0}을 Long으로 바꿔 주므로, 원시 값을
     * 받아 Jackson이 정수로 읽은 경우(Integer·Long)만 통과시킨다. 문자열·소수·지수·boolean·Long 범위 밖(BigInteger)·배열·객체는
     * 역직렬화 오류(400)다. null(필드 없음 포함)은 그대로 두어 {@code @NotNull}이 판정한다. 전역 Jackson 설정은 바꾸지 않는다.
     * {@link WithdrawalRequest}도 같은 규칙으로 쓴다.
     */
    static Long strictLong(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Integer || raw instanceof Long) {
            return ((Number) raw).longValue();
        }
        throw new IllegalArgumentException("expectedMemberId must be a JSON integer");
    }
}
