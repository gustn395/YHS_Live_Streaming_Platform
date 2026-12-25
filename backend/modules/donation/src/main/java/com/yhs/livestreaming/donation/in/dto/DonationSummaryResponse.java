package com.yhs.livestreaming.donation.in.dto;

import com.yhs.livestreaming.donation.app.DonationSummary;
import io.swagger.v3.oas.annotations.media.Schema;

/** 방송의 공개 후원 합계(DN-D050). */
@Schema(description = "방송의 공개 후원 합계")
public record DonationSummaryResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "전체 금액(원). 후원이 없으면 0", example = "150000")
        long totalAmount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "후원 건수. 없으면 0", example = "12")
        long donationCount) {

    public static DonationSummaryResponse from(DonationSummary summary) {
        return new DonationSummaryResponse(summary.totalAmount(), summary.donationCount());
    }
}
