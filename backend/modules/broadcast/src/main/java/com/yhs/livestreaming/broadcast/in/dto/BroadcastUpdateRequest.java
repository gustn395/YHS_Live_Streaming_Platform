package com.yhs.livestreaming.broadcast.in.dto;

import static com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest.DESCRIPTION_MESSAGE;
import static com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest.DESCRIPTION_REGEXP;
import static com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest.TITLE_MESSAGE;
import static com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest.TITLE_REGEXP;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** BC-D028: 제목 필수, 설명 생략·null·공백은 삭제. 생성과 같은 BC-D024 입력 규칙을 적용한다. */
@Schema(description = "방송 수정 요청. 제목은 필수이고 설명을 생략하거나 null·공백으로 보내면 기존 설명을 삭제한다.")
public record BroadcastUpdateRequest(
        @Schema(description = "제목(필수). 앞뒤 공백 제거 후 1~150자, 제어·서식 문자 불가",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "개발 라이브")
        @NotNull(message = TITLE_MESSAGE)
        @Pattern(regexp = TITLE_REGEXP, message = TITLE_MESSAGE)
        String title,
        @Schema(description = "설명. 생략·null·공백이면 기존 설명 삭제. 앞뒤 공백 제거 후 최대 500자, 줄바꿈·탭 외 제어·서식 문자 불가")
        @Pattern(regexp = DESCRIPTION_REGEXP, message = DESCRIPTION_MESSAGE)
        String description) {

    public BroadcastUpdateRequest {
        title = title == null ? null : title.strip();
        description = description == null || description.isBlank() ? null : description.strip();
    }
}
