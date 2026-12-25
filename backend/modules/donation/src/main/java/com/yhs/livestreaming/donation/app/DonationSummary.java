package com.yhs.livestreaming.donation.app;

/** 방송의 공개 후원 합계(DN-D050 (2)). 후원이 없으면 둘 다 0이다. */
public record DonationSummary(long totalAmount, long donationCount) {
}
