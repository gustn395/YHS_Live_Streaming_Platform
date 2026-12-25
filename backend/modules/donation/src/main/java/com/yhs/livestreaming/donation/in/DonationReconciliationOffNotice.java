package com.yhs.livestreaming.donation.in;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 결제 대사가 꺼진 채 기동하면 멈추는 일을 한 번 알린다(DN-D061). Webhook은 그대로 받아 예약을 저장하므로, 대사를 다시 켜면 남은 예약을 조회한다.
 */
@Component
class DonationReconciliationOffNotice {

    private static final Logger log = LoggerFactory.getLogger(DonationReconciliationOffNotice.class);

    private final boolean off;
    private boolean told;

    DonationReconciliationOffNotice(ObjectProvider<DonationReconciliationRunner> runner) {
        this.off = runner.getIfAvailable() == null;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void tell() {
        if (off && !told) {
            told = true;
            log.warn("결제 대사가 꺼져 있다(donation.reconciliation.enabled). Toss Webhook 조회 예약은 저장되지만 처리되지 않는다. "
                    + "주문 만료, UNKNOWN 복구, 외부 취소 감지도 중단된다");
        }
    }
}
