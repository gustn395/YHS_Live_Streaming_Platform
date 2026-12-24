package com.yhs.livestreaming.donation.domain;

/** 후원 주문 상태(DN-D005). 전이 규칙의 원본은 결정 문서다. */
public enum DonationOrderStatus {
    /** 결제 승인 전. 만료 시각이 지나면 DB 값이 그대로여도 만료다(DN-D020). */
    PENDING,
    /** 승인 요청 하나가 선점했다. */
    APPROVING,
    /** 후원 확정. REFUNDED로만 바뀐다. */
    COMPLETED,
    /** 승인이 명확하게 거절됐다(종결). */
    FAILED,
    /** 승인 전에 후원자가 결제를 포기했다(종결). */
    CANCELED,
    /** 승인 없이 유효 시간이 지났다(종결). */
    EXPIRED,
    /** 결제 결과를 판단할 수 없다. 대사가 PG 조회로 확정한다. */
    UNKNOWN,
    /** 완료된 결제가 Toss 쪽에서 전액 취소됐다(종결). */
    REFUNDED
}
