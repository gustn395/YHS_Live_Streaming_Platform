package com.yhs.livestreaming.recording.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 다시보기 재생 설정(RC-D082 (5)). 비밀 값이 아니라 기본값이 정책 값이다. 바꾼 값은 재시작해야 반영된다.
 *
 * @param maxConcurrentChecks 이 서버가 동시에 하는 객체 확인 수
 */
@ConfigurationProperties("recording.playback")
public record PlaybackProperties(Integer maxConcurrentChecks) {

    public PlaybackProperties {
        maxConcurrentChecks = maxConcurrentChecks == null ? 16 : maxConcurrentChecks;
        if (maxConcurrentChecks <= 0) {
            throw new IllegalArgumentException("recording.playback.max-concurrent-checks는 0보다 커야 한다");
        }
    }
}
