package com.yhs.livestreaming.donation.app;

/** 조회한 결제를 주문에 비춰 본 결과. */
public enum LookupOutcome {
    /** 판정이 끝났다. 바꿀 것이 없거나, 바뀌지 않는 값(식별자·금액·통화)이 주문과 달라 다시 조회해도 같은 경우도 포함한다. */
    SETTLED,
    /** 주문의 결제이지만 판정할 근거가 부족하거나 모순된다. */
    INCONCLUSIVE
}
