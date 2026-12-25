package com.yhs.livestreaming.donation.in.dto;

import com.yhs.livestreaming.donation.app.PublicDonationPage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 공개 후원 목록 한 페이지(DN-D048). */
@Schema(description = "공개 후원 목록 한 페이지(확정 시각 내림차순, 같으면 후원 ID 내림차순)")
public record PublicDonationPageResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "이 페이지의 후원") List<PublicDonationResponse> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "다음 페이지 요청의 cursor. 해석하지 않고 그대로 보낸다. hasNext가 거짓이면 null",
                example = "djE6MTc5ODE4NTYwMDEyMzQ1NjoxMDA", nullable = true) String nextCursor,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "다음 페이지가 있는지", example = "true")
        boolean hasNext) {

    public static PublicDonationPageResponse from(PublicDonationPage page) {
        return new PublicDonationPageResponse(page.items().stream().map(PublicDonationResponse::from).toList(),
                page.nextCursor(), page.hasNext());
    }
}
