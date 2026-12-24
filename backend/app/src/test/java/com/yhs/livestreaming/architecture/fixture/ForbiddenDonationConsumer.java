package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.donation.domain.DonationOrder;
import java.util.UUID;

/** 테스트 전용: 다른 모듈에서 후원 주문 엔티티를 참조하면 경계 규칙이 거부해야 한다(G-D015). */
public class ForbiddenDonationConsumer {

    public UUID idOf(DonationOrder order) {
        return order.getOrderId();
    }
}
