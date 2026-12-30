package com.yhs.livestreaming.recording.in.dto;

import com.yhs.livestreaming.recording.app.ReplayPage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 다시보기 목록 한 페이지(RC-D080 (4)). */
@Schema(description = "다시보기 목록 한 페이지(방송 종료 시각 내림차순, 같으면 녹화 ID 내림차순)")
public record RecordingPageResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "이 페이지의 다시보기. size보다 적거나 비어도 뒤 페이지가 있을 수 있다") List<RecordingResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 번호(0부터)", example = "0") int page,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "페이지 크기(1~100)", example = "20") int size,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "전체 수. 목록에서 빠진 삭제된 방송과 탈퇴한 방송자의 다시보기도 센다", example = "3") long totalElements,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "전체 페이지 수. 마지막 페이지인지는 items가 아니라 이 값으로 판단한다", example = "1") int totalPages) {

    public static RecordingPageResponse from(ReplayPage page) {
        return new RecordingPageResponse(page.items().stream().map(RecordingResponse::from).toList(), page.page(),
                page.size(), page.totalElements(), page.totalPages());
    }
}
