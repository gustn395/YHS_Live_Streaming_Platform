package com.yhs.livestreaming.donation.app;

/** 회원 단위 주문 생성 요청 제한 포트(DN-D022). */
public interface DonationOrderRateLimiter {

    /**
     * 요청 하나를 센다. 되돌리지 않는다. DB 트랜잭션 밖에서 부른다.
     *
     * @throws com.yhs.livestreaming.global.error.TooManyRequestsException 한도 초과(429, {@code Retry-After})
     * @throws com.yhs.livestreaming.global.error.BusinessException 저장소 장애로 판정할 수 없음(503)
     */
    void acquire(long memberId);
}
