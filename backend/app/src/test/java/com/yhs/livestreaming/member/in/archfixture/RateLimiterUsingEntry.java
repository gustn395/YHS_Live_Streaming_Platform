package com.yhs.livestreaming.member.in.archfixture;

import com.yhs.livestreaming.member.app.limit.RequestRateLimiter;

/** 테스트 전용(RF-02 ④): DB가 아닌 저장소(Redis) Port를 진입 계층이 쓰는 것은 영속 저장소 Port 규칙 대상이 아니다. */
public class RateLimiterUsingEntry {

    private final RequestRateLimiter limiter;

    RateLimiterUsingEntry(RequestRateLimiter limiter) {
        this.limiter = limiter;
    }
}
