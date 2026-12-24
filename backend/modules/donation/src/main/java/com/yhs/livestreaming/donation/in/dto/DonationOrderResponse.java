package com.yhs.livestreaming.donation.in.dto;

import com.yhs.livestreaming.donation.app.DonationOrderView;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** 후원 주문 응답(DN-D024 (2)). 후원자 자신에게만 준다. */
@Schema(description = "후원 주문")
public record DonationOrderResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "주문 ID. 결제창에 그대로 넘긴다",
                example = "7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f") UUID orderId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "방송 ID", example = "10") long broadcastId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "후원 금액(원)", example = "5000") long amount,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "정규화해 저장한 메시지(없으면 null). HTML로 해석하지 않는 일반 텍스트다", nullable = true) String message,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "주문 상태. 결제 가능 시간이 지난 PENDING은 EXPIRED로 준다", example = "PENDING") DonationOrderStatus status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "결제 가능 기한(UTC). 이 시각부터 만료다", example = "2026-12-24T01:30:00.123456Z") Instant expiresAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "생성 시각(UTC)", example = "2026-12-24T01:00:00.123456Z") Instant createdAt) {

    public static DonationOrderResponse from(DonationOrderView order) {
        return new DonationOrderResponse(order.orderId(), order.broadcastId(), order.amount(), order.message(),
                order.status(), order.expiresAt(), order.createdAt());
    }
}
