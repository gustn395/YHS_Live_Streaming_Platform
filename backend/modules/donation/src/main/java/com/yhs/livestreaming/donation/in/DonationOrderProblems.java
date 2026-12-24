package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.app.InvalidDonationOrderException;
import com.yhs.livestreaming.donation.app.InvalidDonationOrderException.Violation;
import com.yhs.livestreaming.donation.domain.DonationAmount;
import com.yhs.livestreaming.donation.domain.DonationMessage;
import com.yhs.livestreaming.global.error.ProblemResponses;
import java.util.Map;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** 주문 입력 규칙 위반을 400 {@code COMMON_INVALID_INPUT}의 필드 오류로 바꾼다. 입력 원문은 넣지 않는다. */
final class DonationOrderProblems {

    private DonationOrderProblems() {
    }

    static ResponseEntity<ProblemDetail> of(InvalidDonationOrderException ex) {
        return ProblemResponses.invalidInput(ex.violations().stream().map(DonationOrderProblems::error).toList());
    }

    private static Map<String, String> error(Violation violation) {
        return switch (violation) {
            case BROADCAST_ID_INVALID -> error("broadcastId", "방송 ID는 1 이상이어야 합니다.");
            case AMOUNT_MISSING -> error("amount", "후원 금액을 입력해 주세요.");
            case AMOUNT_OUT_OF_RANGE -> error("amount",
                    "후원 금액은 %,d원 이상 %,d원 이하여야 합니다.".formatted(DonationAmount.MIN, DonationAmount.MAX));
            case CLIENT_REQUEST_ID_MISSING -> error("clientRequestId", "요청 ID가 필요합니다.");
            case MESSAGE_CONTROL_CHARACTER -> error("message", "메시지에 줄바꿈이나 제어 문자를 쓸 수 없습니다.");
            case MESSAGE_MALFORMED -> error("message", "메시지에 올바르지 않은 문자가 있습니다.");
            case MESSAGE_TOO_LONG -> error("message", "메시지는 " + DonationMessage.MAX_CODE_POINTS + "자 이하여야 합니다.");
            case PAYMENT_KEY_MISSING -> error("paymentKey", "결제 정보가 필요합니다.");
            case PAYMENT_KEY_MALFORMED -> error("paymentKey", "결제 정보의 형식이 올바르지 않습니다.");
        };
    }

    private static Map<String, String> error(String field, String message) {
        return Map.of("field", field, "message", message);
    }
}
