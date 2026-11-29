package com.yhs.livestreaming.member.app.credential;

import java.net.URI;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 재설정 링크 설정(MB-D034 ②). Frontend 출처는 기본값 없는 환경변수 {@code MEMBER_PASSWORD_RESET_LINK_BASE_URL}로만 받고, 경로 없는
 * https 출처(http는 localhost·127.0.0.1·[::1]만)가 아니면 기동에 실패한다. 토큰은 URL fragment에 넣는다(서버 로그·Referer에
 * 남지 않음).
 */
@ConfigurationProperties("member.password-reset")
public record MemberPasswordResetProperties(String linkBaseUrl) {

    private static final String NAME = "MEMBER_PASSWORD_RESET_LINK_BASE_URL";
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final int MAX_PORT = 65535;

    public MemberPasswordResetProperties {
        linkBaseUrl = requireOrigin(linkBaseUrl);
    }

    public String linkFor(String token) {
        return linkBaseUrl + "/password-reset#token=" + token;
    }

    private static String requireOrigin(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(NAME + "이 없다(기본값 없음)");
        }
        String trimmed = value.strip();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(NAME + " 형식이 잘못됐다");
        }
        String scheme = uri.getScheme();
        boolean bare = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) && uri.getRawQuery() == null
                && uri.getRawFragment() == null && uri.getRawUserInfo() == null;
        if (scheme == null || uri.getHost() == null || !bare) {
            throw new IllegalArgumentException(NAME + "은 경로 없는 http(s) 출처여야 한다");
        }
        // java.net.URI는 포트 범위를 검사하지 않는다(예: :70000도 통과). 생략(-1)이거나 1~65535만 받는다
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > MAX_PORT)) {
            throw new IllegalArgumentException(NAME + "의 포트는 1~65535여야 한다");
        }
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean loopbackHttp = "http".equalsIgnoreCase(scheme) && LOOPBACK.contains(uri.getHost().toLowerCase());
        if (!https && !loopbackHttp) {
            throw new IllegalArgumentException(NAME + "은 https여야 한다(http는 localhost·127.0.0.1·[::1]만)");
        }
        return trimmed;
    }
}
