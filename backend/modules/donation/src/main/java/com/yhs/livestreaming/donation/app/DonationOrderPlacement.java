package com.yhs.livestreaming.donation.app;

/**
 * 주문 생성 결과.
 *
 * @param created 이번 요청이 새로 만들었으면 true, 같은 요청의 기존 주문이면 false(DN-D023 (2))
 */
public record DonationOrderPlacement(DonationOrderView order, boolean created) {
}
