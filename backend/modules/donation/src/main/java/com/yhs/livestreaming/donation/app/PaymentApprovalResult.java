package com.yhs.livestreaming.donation.app;

/** 승인 호출 한 번의 판정(DN-D017). 주문 상태가 아니다. */
public sealed interface PaymentApprovalResult {

    /** 승인됨. 금액·통화·주문을 서버 주문과 비교하는 것은 호출자 책임이다(DN-D017 (5)). */
    record Approved(GatewayPayment payment) implements PaymentApprovalResult {
    }

    /** 결제가 승인되지 않았음이 확인됨. {@code code}는 Allowlist의 PG 오류 코드다. */
    record Rejected(String code) implements PaymentApprovalResult {
    }

    /** 결제됐는지 판단할 수 없음. 실패로 다루지 않고 PG 조회로 확정한다. */
    record Uncertain(String reason) implements PaymentApprovalResult {
    }
}
