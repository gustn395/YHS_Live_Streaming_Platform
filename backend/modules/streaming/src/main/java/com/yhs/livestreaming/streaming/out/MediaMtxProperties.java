package com.yhs.livestreaming.streaming.out;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MediaMTX Control API 조회 설정(ST-D016). 비밀 값이 아니라 기본값을 둔다: {@code http://127.0.0.1:9997}(호스트 localhost 바인딩,
 * ST-D009), connect 1초, read 2초. http·https 이외의 URL, 호스트 없는 URL, 0 이하 Timeout이면 기동에 실패한다.
 */
@ConfigurationProperties("streaming.mediamtx")
public record MediaMtxProperties(URI apiBaseUrl, Duration connectTimeout, Duration readTimeout) {

    public MediaMtxProperties {
        apiBaseUrl = apiBaseUrl == null ? URI.create("http://127.0.0.1:9997") : apiBaseUrl;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(1) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(2) : readTimeout;
        String scheme = apiBaseUrl.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("streaming.mediamtx.api-base-url은 http 또는 https여야 한다");
        }
        if (apiBaseUrl.getHost() == null) {
            throw new IllegalArgumentException("streaming.mediamtx.api-base-url에 호스트가 있어야 한다");
        }
        if (connectTimeout.isZero() || connectTimeout.isNegative()) {
            throw new IllegalArgumentException("streaming.mediamtx.connect-timeout은 0보다 커야 한다");
        }
        if (readTimeout.isZero() || readTimeout.isNegative()) {
            throw new IllegalArgumentException("streaming.mediamtx.read-timeout은 0보다 커야 한다");
        }
    }
}
