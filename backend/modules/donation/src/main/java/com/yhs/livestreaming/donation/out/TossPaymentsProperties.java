package com.yhs.livestreaming.donation.out;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Toss Payments 연동 설정(DN-D018, DN-D019). {@code secretKey}는 기본값 없는 환경변수 {@code TOSS_PAYMENTS_SECRET_KEY}로만 받고
 * 결제위젯 테스트 키({@code test_gsk_…})가 아니면 기동에 실패한다. 오류 메시지와 {@link #toString()}에 키를 넣지 않는다.
 *
 * <p>타임아웃 기본값은 연결 3초, 승인 응답 60초, 조회 응답 10초다. 주소는 https만 받는다(http는 대역용 loopback만).
 */
@ConfigurationProperties("toss.payments")
public record TossPaymentsProperties(String secretKey, URI baseUrl, Duration connectTimeout, Duration confirmReadTimeout,
                                     Duration lookupReadTimeout) {

    private static final Pattern WIDGET_TEST_KEY = Pattern.compile("test_gsk_[A-Za-z0-9_]+");
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    public TossPaymentsProperties {
        if (secretKey == null || !WIDGET_TEST_KEY.matcher(secretKey).matches()) {
            throw new IllegalArgumentException(
                    "TOSS_PAYMENTS_SECRET_KEY(toss.payments.secret-key)는 test_gsk_로 시작하는 결제위젯 테스트 시크릿 키여야 한다");
        }
        baseUrl = baseUrl == null ? URI.create("https://api.tosspayments.com") : baseUrl;
        requireSafe(baseUrl);
        connectTimeout = positive(connectTimeout, Duration.ofSeconds(3), "connect-timeout");
        confirmReadTimeout = positive(confirmReadTimeout, Duration.ofSeconds(60), "confirm-read-timeout");
        lookupReadTimeout = positive(lookupReadTimeout, Duration.ofSeconds(10), "lookup-read-timeout");
    }

    private static void requireSafe(URI url) {
        boolean https = "https".equalsIgnoreCase(url.getScheme());
        boolean loopbackHttp = "http".equalsIgnoreCase(url.getScheme()) && url.getHost() != null
                && LOOPBACK_HOSTS.contains(url.getHost().toLowerCase(Locale.ROOT));
        if (url.getHost() == null || url.getRawUserInfo() != null || !https && !loopbackHttp) {
            throw new IllegalArgumentException(
                    "toss.payments.base-url은 사용자 정보가 없는 https 주소여야 한다(http는 loopback만)");
        }
    }

    private static Duration positive(Duration value, Duration defaultValue, String name) {
        Duration timeout = value == null ? defaultValue : value;
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("toss.payments." + name + "은 0보다 커야 한다");
        }
        return timeout;
    }

    @Override
    public String toString() {
        return "TossPaymentsProperties[secretKey=***, baseUrl=" + baseUrl + ", connectTimeout=" + connectTimeout
                + ", confirmReadTimeout=" + confirmReadTimeout + ", lookupReadTimeout=" + lookupReadTimeout + "]";
    }
}
