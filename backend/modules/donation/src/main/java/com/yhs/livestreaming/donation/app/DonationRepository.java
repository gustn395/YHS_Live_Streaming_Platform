package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.domain.Donation;
import java.time.Instant;

/** 확정 후원 저장소 포트. */
public interface DonationRepository {

    /** 확정 후원을 저장하고 ID가 있는 값을 돌려준다. 호출자 트랜잭션 안에서 부른다. */
    Donation append(Donation donation);

    /** 주문의 후원에 외부 전액 취소를 감지한 시각을 남긴다(DN-D034 (3)). 호출자 트랜잭션 안에서 부른다. */
    void markCanceled(long orderPk, Instant canceledAt);
}
