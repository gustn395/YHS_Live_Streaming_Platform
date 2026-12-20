package com.yhs.livestreaming.broadcast.in.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/**
 * 방송 생성 요청(BC-D024·BC-D026). 소유자는 인증 주체에서만 정하므로 ownerId 필드를 두지 않는다. 처리 순서(MB-D008과 같음):
 * 생성자에서 strip → 설명이 빈 문자열이면 null → Bean Validation이 길이(code point)·금지 문자를 검사한다. 정규식의 반복 횟수는
 * code point 단위라 PostgreSQL 문자 수와 같다. 화면이 확인한 회원의 memberId를 함께 받는다(BC-D077): REST JSON은 정수 리터럴만,
 * 관리 화면 폼은 서버가 그린 숨은 필드 값이다.
 */
@Schema(description = "방송 생성 요청")
public record BroadcastCreateRequest(
        @Schema(description = "제목. 앞뒤 공백을 제거한 뒤 1~150자, 제어·서식 문자 불가", example = "개발 라이브",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = TITLE_MESSAGE)
        @Pattern(regexp = TITLE_REGEXP, message = TITLE_MESSAGE)
        String title,
        @Schema(description = "설명(선택). 앞뒤 공백을 제거한 뒤 최대 500자, 비면 null. 줄바꿈·탭 외 제어·서식 문자 불가",
                example = "Spring Boot 프로젝트 개발 방송")
        @Pattern(regexp = DESCRIPTION_REGEXP, message = DESCRIPTION_MESSAGE)
        String description,
        @Schema(description = "화면이 확인한 회원 ID(로그인한 회원과 같아야 한다, BC-D077). 비교에만 쓰고 소유자를 정하지 않는다",
                example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive
        Long expectedMemberId) {

    static final String TITLE_REGEXP = "^[^\\p{Cc}\\p{Cf}]{1,150}$";
    static final String TITLE_MESSAGE = "제목은 1~150자이고 제어 문자·보이지 않는 서식 문자를 쓸 수 없습니다.";
    static final String DESCRIPTION_REGEXP = "^(?:[\\n\\r\\t]|[^\\p{Cc}\\p{Cf}]){1,500}$";
    static final String DESCRIPTION_MESSAGE = "설명은 500자 이하이고 줄바꿈·탭 외의 제어 문자·보이지 않는 서식 문자를 쓸 수 없습니다.";

    public BroadcastCreateRequest {
        title = title == null ? null : title.strip();
        description = description == null || description.isBlank() ? null : description.strip();
    }

    @JsonCreator
    static BroadcastCreateRequest fromJson(@JsonProperty("title") String title,
                                           @JsonProperty("description") String description,
                                           @JsonProperty("expectedMemberId") Object expectedMemberId) {
        return new BroadcastCreateRequest(title, description, strictLong(expectedMemberId));
    }

    /**
     * Long 범위의 JSON 정수만 받는다(G-D026 (6)). 기본 역직렬화는 {@code "1"}·{@code 1.5}·{@code 1e0}도 Long으로 바꾸므로 원시 값을
     * 받아 정수로 읽힌 경우만 통과시킨다. 나머지는 역직렬화 오류(400)다. null(필드 없음 포함)은 {@code @NotNull}이 판정한다.
     */
    private static Long strictLong(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Integer || raw instanceof Long) {
            return ((Number) raw).longValue();
        }
        throw new IllegalArgumentException("expectedMemberId must be a JSON integer");
    }
}
