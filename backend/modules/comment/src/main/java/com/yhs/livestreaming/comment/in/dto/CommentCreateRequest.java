package com.yhs.livestreaming.comment.in.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 댓글 작성 요청. 작성자는 인증 주체에서만 정하므로 작성자 필드를 두지 않는다(CM-D003). {@code expectedMemberId}는 비교용이다(CM-D024).
 *
 * <p>{@code content}에는 검증 애너테이션을 붙이지 않는다. 본문 규칙은 Domain(CM-D008)에만 있고, 여기서 검증하면 본문 오류가 회원
 * 불일치보다 먼저 나가 판정 순서(CM-D024 (4))가 깨진다.
 */
@Schema(description = "댓글 작성 요청")
public record CommentCreateRequest(
        @Schema(description = "본문. 개행을 \\n으로 통일하고 앞뒤 공백을 지운 뒤 1~1000자(유니코드 문자 기준). 개행·탭 외 제어 문자, "
                + "공백·서식 문자만 있는 본문은 불가", example = "방송 잘 봤습니다!", requiredMode = Schema.RequiredMode.REQUIRED)
        String content,
        @Schema(description = "화면이 보여 준 회원 ID(로그인한 회원과 같아야 한다). 비교에만 쓰고 작성자를 정하지 않는다", example = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive
        Long expectedMemberId) {

    @JsonCreator
    static CommentCreateRequest fromJson(@JsonProperty("content") String content,
                                         @JsonProperty("expectedMemberId") Object expectedMemberId) {
        return new CommentCreateRequest(content, strictLong(expectedMemberId));
    }

    /**
     * Long 범위의 JSON 정수만 받는다(CM-D024 (5)). 기본 역직렬화는 {@code "1"}·{@code 1.5}·{@code 1e0}도 Long으로 바꾸므로 원시 값을 받아
     * 정수로 읽힌 경우만 통과시킨다. 나머지는 역직렬화 오류(400)다. null(필드 없음 포함)은 {@code @NotNull}이 판정한다.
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
