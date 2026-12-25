package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;

/** 테스트 전용: 다른 모듈은 donation의 소비 포트를 구현할 수 있다(DN-D013 (1)). */
public class AllowedDonationConsumer implements DonationCompletedConsumer {

    @Override
    public DonationDeliveryResult consume(DonationCompletedEvent event) {
        return DonationDeliveryResult.CREATED;
    }
}
