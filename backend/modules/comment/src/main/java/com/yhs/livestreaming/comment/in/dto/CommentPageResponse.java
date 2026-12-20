package com.yhs.livestreaming.comment.in.dto;

import com.yhs.livestreaming.comment.app.CommentDetail;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/** 공개 댓글 목록 한 페이지(CM-D014). 작성 시각 내림차순, 같으면 ID 내림차순. */
@Schema(description = "댓글 목록 한 페이지(작성 시각 내림차순, 같으면 ID 내림차순)")
public record CommentPageResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 페이지의 댓글") List<CommentResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 번호(0부터)", example = "0") int page,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 크기(1~100)", example = "20") int size,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "이 방송의 삭제되지 않은 댓글 수", example = "3") long totalElements,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "전체 페이지 수", example = "1") int totalPages) {

    public static CommentPageResponse from(Page<CommentDetail> page) {
        return new CommentPageResponse(page.getContent().stream().map(CommentResponse::from).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
