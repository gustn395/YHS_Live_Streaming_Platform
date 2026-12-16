package com.yhs.livestreaming.chat.in.websocket;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.time.Duration;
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
 * {@code Origin} 헤더 형식(소문자 scheme·host, IPv6는 압축형, 기본 port 생략)으로 정규화해 정확히 일치 비교에 쓴다.
 *
 * <p>{@code heartbeat-interval}은 브로커가 보내고 받는 STOMP heartbeat 간격이다(CH-D046 (3), 기본 10초). 1ms 미만이면 기동에 실패한다.
 *
 * <p>{@code max-subscriptions-per-connection}은 연결 하나가 끝날 때까지 요청할 수 있는 누적 구독 수(CH-D054, 기본 20)다. 로그인 연결은
 * 개인 오류 큐와 방송 Topic 두 건을 구독해야 하므로 2 미만이면 기동에 실패한다. {@code max-connections-per-ip}는 같은 클라이언트 IP의
 * 동시 연결 수(CH-D055, 기본 100. 서버 전체 상한이 아니다)이고 1 미만이면 기동에 실패한다.
 */
@ConfigurationProperties("chat.websocket")
public record ChatWebSocketProperties(List<String> allowedOrigins, Duration heartbeatInterval,
                                      Integer maxSubscriptionsPerConnection, Integer maxConnectionsPerIp) {

    public ChatWebSocketProperties {
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            throw new IllegalArgumentException("chat.websocket.allowed-origins가 비어 있다");
        }
        allowedOrigins = allowedOrigins.stream()
                .map(value -> normalize(value).orElseThrow(() -> new IllegalArgumentException(
                        "chat.websocket.allowed-origins 항목 형식이 잘못됐다: " + value)))
                .distinct()
                .toList();
        heartbeatInterval = heartbeatInterval == null ? Duration.ofSeconds(10) : heartbeatInterval;
        if (heartbeatInterval.toMillis() < 1) {
            throw new IllegalArgumentException("chat.websocket.heartbeat-interval은 1ms 이상이어야 한다: "
                    + heartbeatInterval);
        }
        maxSubscriptionsPerConnection = atLeast(2, "max-subscriptions-per-connection", maxSubscriptionsPerConnection, 20);
        maxConnectionsPerIp = atLeast(1, "max-connections-per-ip", maxConnectionsPerIp, 100);
    }

    private static int atLeast(int minimum, String name, Integer value, int defaultValue) {
        int resolved = value == null ? defaultValue : value;
        if (resolved < minimum) {
            throw new IllegalArgumentException("chat.websocket." + name + "은 " + minimum + " 이상이어야 한다: " + resolved);
        }
        return resolved;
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
        Optional<String> origin = host.startsWith("[") ? ipv6Host(host) : Optional.of(host.toLowerCase(Locale.ROOT));
        boolean defaultPort = port == -1 || ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return origin.map(h -> scheme + "://" + h + (defaultPort ? "" : ":" + port));
    }

    /**
     * {@code [IPv6]} 리터럴을 브라우저 Origin(WHATWG URL) 형식으로 직렬화한다: 8개 16비트 조각을 소문자·앞자리 0 없이 쓰고, 2조각
     * 이상인 가장 긴 0 구간(같으면 앞쪽)을 {@code ::}로 줄인다. IPv4 혼합형도 16진수 조각으로 쓴다. 리터럴만 해석하므로 DNS 조회는
     * 없다. zone({@code %})이나 형식 오류면 비어 있다.
     */
    private static Optional<String> ipv6Host(String bracketed) {
        if (bracketed.contains("%") || !bracketed.endsWith("]")) {
            return Optional.empty();
        }
        byte[] bytes;
        try {
            InetAddress address = InetAddress.getByName(bracketed); // "[...]"은 IPv6 리터럴로만 해석된다
            bytes = address.getAddress();
        } catch (UnknownHostException e) {
            return Optional.empty();
        }
        int[] pieces = new int[8];
        if (bytes.length == 4) { // ::ffff:a.b.c.d를 Java가 IPv4로 돌려준 경우
            pieces[5] = 0xffff;
            pieces[6] = ((bytes[0] & 0xff) << 8) | (bytes[1] & 0xff);
            pieces[7] = ((bytes[2] & 0xff) << 8) | (bytes[3] & 0xff);
        } else {
            for (int i = 0; i < 8; i++) {
                pieces[i] = ((bytes[2 * i] & 0xff) << 8) | (bytes[2 * i + 1] & 0xff);
            }
        }
        int bestStart = -1;
        int bestLength = 1;
        for (int i = 0; i < 8; i++) {
            int length = 0;
            while (i + length < 8 && pieces[i + length] == 0) {
                length++;
            }
            if (length > bestLength) {
                bestStart = i;
                bestLength = length;
            }
        }
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                out.append(i == 0 ? "::" : ":");
                i += bestLength - 1;
                continue;
            }
            out.append(Integer.toHexString(pieces[i]));
            if (i < 7) {
                out.append(':');
            }
        }
        return Optional.of(out.append(']').toString());
    }
}
