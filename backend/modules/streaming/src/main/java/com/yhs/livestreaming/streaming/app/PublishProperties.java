package com.yhs.livestreaming.streaming.app;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.security.web.util.matcher.IpAddressMatcher;

/**
 * 송출 인증·미디어 주소 설정(ST-D019·ST-D020). app 계층이 판정에 쓰고, in(인증 요청 비밀 검사)·out(Control API 호출)이 이 값을 받는다.
 *
 * <ul>
 *   <li>{@code authSecret}: MediaMTX → Spring 인증 요청 비밀({@code authHTTPAddress}의 user:pass 중 pass). 기본값 없음.</li>
 *   <li>{@code apiSecret}: Spring → MediaMTX Control API 비밀(MediaMTX가 {@code action=api} 인증 요청 본문으로 넘김). 기본값 없음.</li>
 *   <li>{@code apiAllowedNetworks}: {@code action=api} 허용 IP 대역(CIDR, ST-D009와 같은 기본값).</li>
 *   <li>{@code credentialTtl}: 자격증명 TTL(기본 300초).</li>
 *   <li>{@code mediaPublicBaseUrl}: 송출·시청 주소({@code publishUrl}·{@code playbackUrl})의 출처. 비밀이 아니다. https만, http는 localhost만.</li>
 * </ul>
 *
 * 두 비밀은 32~256자 URL 안전 문자(영숫자·{@code -}·{@code _})이고 서로 달라야 한다. 없거나 비거나 형식이 틀리면 기동에 실패한다
 * (MB-D007 관례). 오류 메시지·{@link #toString()}에는 비밀 값을 넣지 않는다.
 */
@ConfigurationProperties("streaming.publish")
public record PublishProperties(String authSecret, String apiSecret, List<String> apiAllowedNetworks,
                                Duration credentialTtl, URI mediaPublicBaseUrl) {

    /** MediaMTX가 인증 요청에 보내는 Basic 사용자 이름({@code authHTTPAddress}의 user). */
    public static final String MEDIAMTX_AUTH_USER = "mediamtx";
    /** Spring이 Control API 호출에 보내는 Basic 사용자 이름. MediaMTX가 {@code action=api} 요청의 user로 넘긴다. */
    public static final String CONTROL_API_USER = "yhs-backend";

    private static final Pattern SECRET = Pattern.compile("[A-Za-z0-9_-]{32,256}");
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*");
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

    public PublishProperties {
        requireSecret(authSecret, "streaming.publish.auth-secret");
        requireSecret(apiSecret, "streaming.publish.api-secret");
        if (authSecret.equals(apiSecret)) {
            throw new IllegalArgumentException("streaming.publish.auth-secret과 api-secret은 서로 다른 값이어야 한다");
        }
        apiAllowedNetworks = apiAllowedNetworks == null || apiAllowedNetworks.isEmpty()
                ? List.of("127.0.0.1/32", "::1/128", "10.251.0.0/24") : List.copyOf(apiAllowedNetworks);
        apiAllowedNetworks.forEach(PublishProperties::requireNetwork);
        credentialTtl = credentialTtl == null ? Duration.ofSeconds(300) : credentialTtl;
        if (credentialTtl.isZero() || credentialTtl.isNegative()) {
            throw new IllegalArgumentException("streaming.publish.credential-ttl은 0보다 커야 한다");
        }
        mediaPublicBaseUrl = mediaPublicBaseUrl == null ? URI.create("https://localhost:8443") : mediaPublicBaseUrl;
        requireMediaBaseUrl(mediaPublicBaseUrl);
    }

    /** {@code action=api} 요청의 클라이언트 IP가 허용 대역 안인지. IP 리터럴이 아니면 거부한다(이름 조회를 하지 않는다). */
    public boolean allowsApiClient(String ip) {
        if (ip == null || !isIpLiteral(ip)) {
            return false;
        }
        return apiAllowedNetworks.stream().anyMatch(network -> new IpAddressMatcher(network).matches(ip));
    }

    /** 송출 주소(WHIP): {@code <출처>/live/<streamPathId>/whip}(ST-D007·ST-D022). */
    public String publishUrl(String streamPathId) {
        return mediaUrl(streamPathId, "whip");
    }

    /** 시청(WHEP) 주소. 경로는 {@code live/<streamPathId>}다(ST-D007·ST-D022). */
    public String playbackUrl(String streamPathId) {
        return mediaUrl(streamPathId, "whep");
    }

    private String mediaUrl(String streamPathId, String protocol) {
        String base = mediaPublicBaseUrl.toString();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/live/" + streamPathId + "/" + protocol;
    }

    @Override
    public String toString() {
        return "PublishProperties[authSecret=***, apiSecret=***, apiAllowedNetworks=" + apiAllowedNetworks
                + ", credentialTtl=" + credentialTtl + ", mediaPublicBaseUrl=" + mediaPublicBaseUrl + "]";
    }

    private static void requireSecret(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + "가 없다(기본값 없음, 환경변수로 설정)");
        }
        if (!SECRET.matcher(value).matches()) {
            throw new IllegalArgumentException(name + "는 32~256자 영숫자·-·_여야 한다");
        }
    }

    private static void requireNetwork(String network) {
        String[] parts = network == null ? new String[0] : network.split("/", -1);
        InetAddress address = parts.length == 2 ? parseIpLiteral(parts[0]) : null;
        if (address == null) {
            throw new IllegalArgumentException("streaming.publish.api-allowed-networks 값은 IP/접두사 길이 형식이어야 한다: " + network);
        }
        // 상한은 변환된 주소 길이로 정한다(::ffff:a.b.c.d는 IPv4 4바이트로 바뀌어 32, IpAddressMatcher와 같다)
        int max = address.getAddress().length * 8;
        int prefix;
        try {
            prefix = Integer.parseInt(parts[1]);
        } catch (NumberFormatException ex) {
            prefix = -1;
        }
        if (prefix < 0 || prefix > max) {
            throw new IllegalArgumentException("streaming.publish.api-allowed-networks 접두사 길이가 범위를 벗어났다: " + network);
        }
    }

    private static boolean isIpLiteral(String value) {
        return parseIpLiteral(value) != null;
    }

    /** IP 리터럴이면 변환한 주소, 아니면 null. */
    private static InetAddress parseIpLiteral(String value) {
        if (!IPV4.matcher(value).matches() && !IPV6.matcher(value).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(value); // 리터럴 형식만 넘어오므로 이름 조회가 일어나지 않는다
        } catch (UnknownHostException ex) {
            return null;
        }
    }

    private static void requireMediaBaseUrl(URI url) {
        String scheme = url.getScheme();
        String host = url.getHost();
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean localHttp = "http".equalsIgnoreCase(scheme) && host != null && LOCAL_HOSTS.contains(host.toLowerCase());
        if (!https && !localHttp) {
            throw new IllegalArgumentException("streaming.publish.media-public-base-url은 https여야 한다(http는 localhost만)");
        }
        if (host == null || url.getRawUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null
                || (url.getRawPath() != null && !url.getRawPath().isEmpty() && !"/".equals(url.getRawPath()))) {
            throw new IllegalArgumentException("streaming.publish.media-public-base-url은 경로·사용자 정보·쿼리 없는 출처여야 한다");
        }
    }
}
