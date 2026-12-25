package com.yhs.livestreaming.donation.app;

/** 공개 후원과 조회 시점의 후원자 닉네임(DN-D052). */
public record PublicDonationItem(PublicDonation donation, String donorNickname) {
}
