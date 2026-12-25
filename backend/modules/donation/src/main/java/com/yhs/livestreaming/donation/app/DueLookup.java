package com.yhs.livestreaming.donation.app;

import java.time.Instant;
import java.util.UUID;

/**
 * 결제를 조회할 때가 된 주문.
 *
 * @param lookupCount 지금 상태가 된 뒤 이미 조회한 횟수
 * @param completedAt 후원 확정 시각. UNKNOWN 주문이면 null이다
 */
public record DueLookup(UUID orderId, String paymentKey, int lookupCount, Instant completedAt) {

    /** 로그에 {@code paymentKey}가 남지 않게 한다. */
    @Override
    public String toString() {
        return "DueLookup[orderId=" + orderId + ", lookupCount=" + lookupCount + ", completedAt=" + completedAt + "]";
    }
}
