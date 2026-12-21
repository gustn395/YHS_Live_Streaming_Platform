package com.yhs.livestreaming.broadcast.in.dto;

import com.yhs.livestreaming.broadcast.app.BroadcastDetail;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/** 공개 목록 한 페이지(BC-D031·BC-D033). LIVE 다음 INTERRUPTED, 시작 시각 내림차순, 같으면 ID 내림차순. */
@Schema(description = "공개 방송 목록 한 페이지(LIVE 먼저, 같은 상태는 시작 시각 내림차순, 같으면 ID 내림차순)")
public record PublicBroadcastPageResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 페이지의 방송") List<PublicBroadcastResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 번호(0부터)", example = "0") int page,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 크기(1~100)", example = "20") int size,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "조건에 맞는 공개 방송 수", example = "3") long totalElements,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "전체 페이지 수", example = "1") int totalPages) {

    public static PublicBroadcastPageResponse from(Page<BroadcastDetail> page) {
        return new PublicBroadcastPageResponse(page.getContent().stream().map(PublicBroadcastResponse::from).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
