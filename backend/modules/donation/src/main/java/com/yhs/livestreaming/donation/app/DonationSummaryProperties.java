package com.yhs.livestreaming.donation.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 공개 후원 합계 설정(DN-D059). 비밀 값이 아니라 기본값이 정책 값이다. 바꾼 값은 재시작해야 반영된다.
 *
 * @param maxConcurrent 이 서버가 동시에 실행하는 합계 조회 수. 모든 방송이 함께 쓴다
 */
@ConfigurationProperties("donation.summary")
public record DonationSummaryProperties(Integer maxConcurrent) {

    public DonationSummaryProperties {
        maxConcurrent = maxConcurrent == null ? 2 : maxConcurrent;
        if (maxConcurrent <= 0) {
            throw new IllegalArgumentException("donation.summary.max-concurrent는 0보다 커야 한다");
        }
    }
}
