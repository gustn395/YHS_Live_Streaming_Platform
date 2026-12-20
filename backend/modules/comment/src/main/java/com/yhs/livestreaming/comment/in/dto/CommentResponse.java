package com.yhs.livestreaming.comment.in.dto;

import com.yhs.livestreaming.comment.app.CommentDetail;
import com.yhs.livestreaming.comment.domain.Comment;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 댓글 응답(CM-D012). 저장된 값과 member에서 조회한 작성자 닉네임이다. */
@Schema(description = "댓글")
public record CommentResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "댓글 ID", example = "100") long id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "작성자 회원 ID", example = "3") long authorId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "작성자 닉네임", example = "시청자01") String authorNickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "정규화해 저장한 본문. HTML로 해석하지 않는 일반 텍스트다", example = "방송 잘 봤습니다!") String content,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "작성 시각(UTC)", example = "2026-11-17T01:00:00.123456Z") Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "수정 시각(UTC)", example = "2026-11-17T01:00:00.123456Z") Instant updatedAt) {

    public static CommentResponse from(CommentDetail detail) {
        Comment comment = detail.comment();
        return new CommentResponse(comment.getId(), comment.getBroadcastId(), comment.getAuthorId(),
                detail.authorNickname(), comment.getContent(), comment.getCreatedAt(), comment.getUpdatedAt());
    }
}
