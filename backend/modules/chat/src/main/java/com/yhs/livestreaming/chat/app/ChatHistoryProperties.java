package com.yhs.livestreaming.chat.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 채팅 기록 조회 설정(CH-D083). 비밀 값이 아니라 기본값이 정책 값이다. 바꾼 값은 재시작해야 반영된다.
 *
 * @param fromMaxConcurrent 이 서버가 동시에 실행하는 시각 기준 조회 수. 모든 방송이 함께 쓴다
 */
@ConfigurationProperties("chat.history")
public record ChatHistoryProperties(Integer fromMaxConcurrent) {

    public ChatHistoryProperties {
        fromMaxConcurrent = fromMaxConcurrent == null ? 4 : fromMaxConcurrent;
        if (fromMaxConcurrent <= 0) {
            throw new IllegalArgumentException("chat.history.from-max-concurrent는 0보다 커야 한다");
        }
    }
}
