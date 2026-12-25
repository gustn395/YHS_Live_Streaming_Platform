package com.yhs.livestreaming.donation.app;

import java.time.Duration;

/**
 * 외부 결제(PG) 승인·조회 포트(DN-D002, DN-D017). 구현은 다시 시도하지 않으며(DN-D018), 통신·응답 문제를 예외로 던지지 않고 불확실로
 * 돌려준다. 승인은 오래 걸릴 수 있으므로 DB 트랜잭션 밖에서 부른다(DN-D006 (2)).
 */
public interface PaymentGateway {

    /** 결제를 승인한다. 같은 주문은 항상 같은 멱등키로 보낸다. */
    PaymentApprovalResult approve(PaymentApprovalCommand command);

    /** 서버에 저장한 {@code paymentKey}로 결제를 조회한다. */
    PaymentLookupResult findPayment(String paymentKey);

    /** 승인 호출 한 번이 가장 오래 걸릴 수 있는 시간. 설정된 연결·응답 타임아웃의 합이다(DN-D031 (6)). */
    Duration maxApprovalTime();
}
