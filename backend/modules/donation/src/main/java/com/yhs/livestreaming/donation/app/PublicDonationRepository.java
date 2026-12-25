package com.yhs.livestreaming.donation.app;

import java.util.List;

/** 공개 후원 조회 포트. 목록과 합계는 같은 공개 조건을 쓴다(DN-D050 (1)). */
public interface PublicDonationRepository {

    /**
     * 확정 시각 내림차순, 같으면 후원 ID 내림차순으로 최대 {@code limit}건.
     *
     * @param after 이 위치 다음부터. null이면 처음부터
     */
    List<PublicDonation> findPage(long broadcastId, DonationCursor after, int limit);

    DonationSummary summarize(long broadcastId);
}
