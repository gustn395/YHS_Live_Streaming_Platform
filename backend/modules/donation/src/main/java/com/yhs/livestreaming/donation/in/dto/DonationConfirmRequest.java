package com.yhs.livestreaming.donation.in.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yhs.livestreaming.donation.app.DonationConfirmCommand;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** 결제 승인 요청(DN-D026). 두 값은 저장된 주문과 비교하는 데만 쓰고, 결제 금액은 서버의 주문 금액이다. */
@Schema(description = "결제 승인 요청")
public record DonationConfirmRequest(
        @Schema(description = "결제창이 돌려준 결제 키. 공백·제어 문자 없이 200자 이하", example = "tgen_20261224170000abcd1",
                maxLength = DonationOrder.PAYMENT_KEY_MAX_LENGTH, requiredMode = Schema.RequiredMode.REQUIRED)
        String paymentKey,
        @Schema(description = "결제창이 돌려준 금액(원, 정수). 주문 금액과 같아야 한다", example = "5000",
                requiredMode = Schema.RequiredMode.REQUIRED)
        Long amount) {

    @JsonCreator
    static DonationConfirmRequest fromJson(@JsonProperty("paymentKey") Object paymentKey,
                                           @JsonProperty("amount") Object amount) {
        return new DonationConfirmRequest(StrictJson.text("paymentKey", paymentKey), StrictJson.amount(amount));
    }

    public DonationConfirmCommand toCommand(UUID orderId, long donorId) {
        return new DonationConfirmCommand(orderId, donorId, paymentKey, amount);
    }

    /** 로그에 {@code paymentKey}가 남지 않게 한다. */
    @Override
    public String toString() {
        return "DonationConfirmRequest[amount=" + amount + "]";
    }
}
