package com.yhs.livestreaming.broadcast.in.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 방송 생성 요청(BC-D024·BC-D026). 소유자는 인증 주체에서만 정하므로 ownerId 필드를 두지 않는다. 처리 순서(MB-D008과 같음):
 * 생성자에서 strip → 설명이 빈 문자열이면 null → Bean Validation이 길이(code point)·금지 문자를 검사한다. 정규식의 반복 횟수는
 * code point 단위라 PostgreSQL 문자 수와 같다.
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
        String description) {

    static final String TITLE_REGEXP = "^[^\\p{Cc}\\p{Cf}]{1,150}$";
    static final String TITLE_MESSAGE = "제목은 1~150자이고 제어 문자·보이지 않는 서식 문자를 쓸 수 없습니다.";
    static final String DESCRIPTION_REGEXP = "^(?:[\\n\\r\\t]|[^\\p{Cc}\\p{Cf}]){1,500}$";
    static final String DESCRIPTION_MESSAGE = "설명은 500자 이하이고 줄바꿈·탭 외의 제어 문자·보이지 않는 서식 문자를 쓸 수 없습니다.";

    public BroadcastCreateRequest {
        title = title == null ? null : title.strip();
        description = description == null || description.isBlank() ? null : description.strip();
    }
}
