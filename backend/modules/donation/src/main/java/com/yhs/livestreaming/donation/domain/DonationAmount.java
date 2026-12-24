package com.yhs.livestreaming.donation.domain;

/** 후원 금액(DN-D004 (1)): KRW 정수 원 단위, {@value #MIN}원 이상 {@value #MAX}원 이하. */
public record DonationAmount(long won) {

    public static final long MIN = 1_000;
    public static final long MAX = 1_000_000;

    public DonationAmount {
        if (!isAllowed(won)) {
            throw new IllegalArgumentException("donation amount out of range");
        }
    }

    public static boolean isAllowed(long won) {
        return won >= MIN && won <= MAX;
    }
}
