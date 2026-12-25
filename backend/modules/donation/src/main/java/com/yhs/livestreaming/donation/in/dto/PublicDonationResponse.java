package com.yhs.livestreaming.donation.in.dto;

import com.yhs.livestreaming.donation.app.PublicDonation;
import com.yhs.livestreaming.donation.app.PublicDonationItem;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** 공개 후원 한 건(DN-D053). 누구나 볼 수 있으므로 회원 ID·주문 ID·결제 정보를 담지 않는다. */
@Schema(description = "공개 후원")
public record PublicDonationResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "후원 ID", example = "100") long donationId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "조회 시점의 후원자 닉네임. 회원 데이터를 찾을 수 없으면 \"알 수 없는 회원\"", example = "시청자01")
        String donorNickname,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "후원 금액(원)", example = "5000") long amount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "후원 메시지(없으면 null). HTML로 해석하지 않는 일반 텍스트다", nullable = true) String message,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "후원이 확정된 시각(UTC)", example = "2026-12-25T08:00:00.123456Z") Instant completedAt) {

    static PublicDonationResponse from(PublicDonationItem item) {
        PublicDonation donation = item.donation();
        return new PublicDonationResponse(donation.donationId(), item.donorNickname(), donation.amount(),
                donation.message(), donation.completedAt());
    }
}
