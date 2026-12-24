package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.domain.Donation;

/** 확정 후원 저장소 포트. */
public interface DonationRepository {

    /** 확정 후원을 저장하고 ID가 있는 값을 돌려준다. 호출자 트랜잭션 안에서 부른다. */
    Donation append(Donation donation);
}
