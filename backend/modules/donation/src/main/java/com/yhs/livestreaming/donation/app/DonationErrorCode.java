package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** donation 모듈 오류 코드(G-D003, DN-D024). detail은 사용자에게 보여 줄 기본 문구다. */
public enum DonationErrorCode implements ErrorCode {
    /** 없는 주문과 다른 회원의 주문을 구분하지 않는다. */
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "DONATION_ORDER_NOT_FOUND", "후원 주문을 찾을 수 없습니다."),
    /** 만료됐거나 이미 결제가 진행·종결된 주문의 결제 포기. */
    ORDER_NOT_CANCELABLE(HttpStatus.CONFLICT, "DONATION_ORDER_NOT_CANCELABLE", "지금은 취소할 수 없는 후원 주문입니다."),
    /** 요청 금액이 주문 금액과 다르다(DN-D026 (2)). */
    AMOUNT_MISMATCH(HttpStatus.CONFLICT, "DONATION_AMOUNT_MISMATCH", "결제 금액이 후원 주문과 다릅니다."),
    /** 저장된 것과 다르거나 다른 주문이 이미 쓴 paymentKey다(DN-D026 (2)·(3)). */
    PAYMENT_KEY_MISMATCH(HttpStatus.CONFLICT, "DONATION_PAYMENT_KEY_MISMATCH", "결제 정보가 후원 주문과 맞지 않습니다."),
    /** 결제가 명확하게 거절된 주문. PG 오류 코드는 드러내지 않는다(DN-D029). */
    PAYMENT_REJECTED(HttpStatus.CONFLICT, "DONATION_PAYMENT_REJECTED", "결제가 거절되었습니다. 다른 결제 수단으로 다시 후원해 주세요."),
    /** 취소·만료·환불된 주문의 승인 요청(DN-D026 (5)). */
    ORDER_NOT_CONFIRMABLE(HttpStatus.CONFLICT, "DONATION_ORDER_NOT_CONFIRMABLE", "결제를 진행할 수 없는 후원 주문입니다."),
    /** 같은 clientRequestId로 다른 내용을 보냈다(DN-D023 (2)). */
    REQUEST_ID_CONFLICT(HttpStatus.CONFLICT, "DONATION_REQUEST_ID_CONFLICT",
            "같은 요청 ID로 다른 내용의 후원 주문이 이미 있습니다."),
    BROADCAST_NOT_LIVE(HttpStatus.CONFLICT, "DONATION_BROADCAST_NOT_LIVE", "방송 중일 때만 후원할 수 있습니다."),
    SELF_NOT_ALLOWED(HttpStatus.CONFLICT, "DONATION_SELF_NOT_ALLOWED", "본인 방송에는 후원할 수 없습니다."),
    /** 수신자의 회원 상태나 사유를 드러내지 않는다(DN-D024 (6)). */
    RECIPIENT_UNAVAILABLE(HttpStatus.CONFLICT, "DONATION_RECIPIENT_UNAVAILABLE", "지금은 이 방송에 후원할 수 없습니다."),
    /** 동시에 실행하는 합계 조회가 한도에 찼다. 기다리지 않고 거부한다(DN-D059). */
    SUMMARY_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "DONATION_SUMMARY_BUSY", "지금은 후원 합계를 조회할 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    /** 없는 방송과 삭제된 방송을 구분하지 않는다. 문자열만 Broadcast와 같고 그 Enum은 참조하지 않는다. */
    BROADCAST_NOT_FOUND(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND", "방송을 찾을 수 없습니다."),
    /** 화면이 보여 준 회원과 인증된 회원이 다르다. 문자열만 Member와 같고 그 Enum은 참조하지 않는다(G-D026). */
    EXPECTED_MEMBER_MISMATCH(HttpStatus.CONFLICT, "MEMBER_EXPECTED_MEMBER_MISMATCH",
            "로그인한 회원이 바뀌었습니다. 화면을 새로 고친 뒤 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String code;
    private final String detail;

    DonationErrorCode(HttpStatus status, String code, String detail) {
        this.status = status;
        this.code = code;
        this.detail = detail;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }

    /** 기본 문구로 만든 거부 예외. */
    public BusinessException toException() {
        return new BusinessException(this, detail);
    }
}
