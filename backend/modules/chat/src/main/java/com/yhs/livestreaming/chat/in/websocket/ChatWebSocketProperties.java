package com.yhs.livestreaming.chat.in.websocket;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * WebSocket 핸드셰이크 허용 출처 목록(CH-D015 (3)). 값은 기본값 없는 필수 환경변수 {@code CHAT_WEBSOCKET_ALLOWED_ORIGINS}
 * (쉼표 구분)로 받고 test 프로필만 설정 파일에 둔다.
 *
 * <p>항목은 {@code http}·{@code https} scheme + host + 선택적 port만 허용한다. path(끝의 {@code /} 포함)·query·fragment·
 * userinfo, 와일드카드·패턴({@code *}), {@code null}, 형식 오류가 하나라도 있거나 목록이 비면 기동에 실패한다. 값은 브라우저가 보내는
 * {@code Origin} 헤더 형식(소문자 scheme·host, 기본 port 생략)으로 정규화해 정확히 일치 비교에 쓴다.
 */
@ConfigurationProperties("chat.websocket")
public record ChatWebSocketProperties(List<String> allowedOrigins) {

    public ChatWebSocketProperties {
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            throw new IllegalArgumentException("chat.websocket.allowed-origins가 비어 있다");
        }
        allowedOrigins = allowedOrigins.stream()
                .map(value -> normalize(value).orElseThrow(() -> new IllegalArgumentException(
                        "chat.websocket.allowed-origins 항목 형식이 잘못됐다: " + value)))
                .distinct()
                .toList();
    }

    /**
     * 출처 값을 브라우저가 보내는 {@code Origin} 형식({@code scheme://host[:port]}, 소문자·기본 port 생략)으로 정규화한다. 허용 형식이
     * 아니면 비어 있다. 핸드셰이크는 들어온 값을 정규화하지 않고 이 결과와 글자 그대로 비교한다.
     */
    private static Optional<String> normalize(String value) {
        if (value == null || value.isBlank() || value.contains("*") || !value.equals(value.strip())) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return Optional.empty();
        }
        String host = uri.getHost();
        boolean emptyPath = uri.getRawPath() == null || uri.getRawPath().isEmpty();
        if (host == null || uri.getRawUserInfo() != null || !emptyPath || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            return Optional.empty();
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            return Optional.empty();
        }
        boolean defaultPort = port == -1 || ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return Optional.of(scheme + "://" + host.toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port));
    }
}
