package com.yhs.livestreaming.broadcast.in.dto;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/** 내 방송 한 페이지(BC-D025). createdAt 내림차순, 같으면 id 내림차순. */
@Schema(description = "내 방송 한 페이지(등록 시각 내림차순, 같으면 ID 내림차순)")
public record MyBroadcastPageResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 페이지의 방송") List<MyBroadcastResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 번호(0부터)", example = "0") int page,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 크기(1~100)", example = "20") int size,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "논리 삭제되지 않은 내 방송 수", example = "3") long totalElements,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "전체 페이지 수", example = "1") int totalPages) {

    public static MyBroadcastPageResponse from(Page<Broadcast> page) {
        return new MyBroadcastPageResponse(page.getContent().stream().map(MyBroadcastResponse::from).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
