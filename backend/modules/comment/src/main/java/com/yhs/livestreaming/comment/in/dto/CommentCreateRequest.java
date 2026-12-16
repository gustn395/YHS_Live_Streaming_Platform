package com.yhs.livestreaming.comment.in.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 댓글 작성 요청. 작성자는 인증 주체에서만 정하므로 작성자 필드를 두지 않는다(CM-D003). 본문 규칙은 Domain(CM-D008)에만 있어 여기서
 * 검증하지 않는다.
 */
@Schema(description = "댓글 작성 요청")
public record CommentCreateRequest(
        @Schema(description = "본문. 개행을 \\n으로 통일하고 앞뒤 공백을 지운 뒤 1~1000자(유니코드 문자 기준). 개행·탭 외 제어 문자, "
                + "공백·서식 문자만 있는 본문은 불가", example = "방송 잘 봤습니다!", requiredMode = Schema.RequiredMode.REQUIRED)
        String content) {
}
