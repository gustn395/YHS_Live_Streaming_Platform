package com.yhs.livestreaming.member.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.member.app.api.ClientIpApi;
import com.yhs.livestreaming.member.app.limit.ClientAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;

/** MB-T136·MB-T137·MB-T138·MB-T141: 신뢰 프록시 기반 클라이언트 IP 판정(MB-D050). */
@ExtendWith(OutputCaptureExtension.class)
class ClientIpResolverTest {

    private static final String PROXY = "10.247.0.1";
    private static final String CLIENT = "198.51.100.23";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-13T10:00:00Z"));

    private ClientIpResolver resolver(String... trusted) {
        return new ClientIpResolver(new MemberClientIpProperties(List.of(trusted)), clock);
    }

    // ---- MB-T136: 기본값(신뢰 대역 없음)

    @Test
    void withoutTrustedProxiesForwardedHeadersNeverChangeTheResult() { // MB-D050 ⑨
        ClientIpResolver resolver = resolver();
        MockHttpServletRequest request = request(PROXY, "203.0.113.99");
        request.addHeader("Forwarded", "for=203.0.113.98");

        assertThat(resolver.resolve(request).value()).isEqualTo(PROXY);
    }

    @Test
    void ipv6DirectPeerIsKeyedBySlash64EvenWithDefaults() { // MB-D052 ④
        ClientIpResolver resolver = resolver();
        ClientAddress a = resolver.resolve(request("2001:db8:aa:bb::1"));
        ClientAddress b = resolver.resolve(request("2001:db8:aa:bb::2"));

        assertThat(a.rateLimitSubject()).isEqualTo(b.rateLimitSubject());
    }

    // ---- MB-T137: 신뢰 홉 판정

    @Test
    void trustedPeerUsesTheRightmostUntrustedAddress() {
        assertThat(resolver(PROXY).resolve(request(PROXY, CLIENT)).value()).isEqualTo(CLIENT);
    }

    @Test
    void chainedTrustedProxiesAreSkippedFromTheRight() {
        ClientIpResolver resolver = resolver(PROXY, "10.10.0.0/16");
        assertThat(resolver.resolve(request(PROXY, "203.0.113.1, " + CLIENT + ", 10.10.1.1, 10.10.2.2")).value())
                .isEqualTo(CLIENT);
    }

    @Test
    void multipleHeaderLinesAreJoinedInArrivalOrder() {
        ClientIpResolver resolver = resolver(PROXY, "10.10.0.0/16");
        MockHttpServletRequest request = request(PROXY, "203.0.113.1", CLIENT + ", 10.10.1.1");
        assertThat(resolver.resolve(request).value()).isEqualTo(CLIENT);

        MockHttpServletRequest lastLineHasTheClient = request(PROXY, "203.0.113.1, 10.10.1.1", CLIENT);
        assertThat(resolver.resolve(lastLineHasTheClient).value()).isEqualTo(CLIENT);
    }

    @Test
    void untrustedPeerIgnoresTheHeader() {
        assertThat(resolver(PROXY).resolve(request("192.0.2.50", CLIENT)).value()).isEqualTo("192.0.2.50");
    }

    @Test
    void trustDecisionUsesTheFullAddressNotTheSlash64() { // MB-D050 ⑤: 같은 /64의 다른 주소는 신뢰되지 않는다
        ClientIpResolver resolver = resolver("2001:db8::1/128");
        assertThat(resolver.resolve(request("2001:db8::2", CLIENT)).value()).isEqualTo("2001:db8::2");
        assertThat(resolver.resolve(request("2001:db8::1", CLIENT)).value()).isEqualTo(CLIENT);
    }

    @Test
    void forwardedValuesAreNormalized() {
        assertThat(resolver(PROXY).resolve(request(PROXY, "::FFFF:198.51.100.23")).value()).isEqualTo(CLIENT);
    }

    // ---- MB-T138: 직전 홉 대체·왼쪽 값 무영향

    @Test
    void missingHeaderFallsBackToThePeer() {
        assertThat(resolver(PROXY).resolve(request(PROXY)).value()).isEqualTo(PROXY);
    }

    @Test
    void invalidValueAtTheDecisionPositionFallsBackToThePeer() {
        ClientIpResolver resolver = resolver(PROXY);
        for (String bad : new String[]{"", " ", "unknown", "client.example", "198.51.100.23:443", "[2001:db8::1]",
                "fe80::1%eth0", "1.2.3", "010.1.1.1", "198.51.100.23, "}) {
            assertThat(resolver.resolve(request(PROXY, bad)).value()).as(bad).isEqualTo(PROXY);
        }
    }

    @Test
    void allTrustedAddressesFallBackToThePeer() {
        ClientIpResolver resolver = resolver(PROXY, "10.10.0.0/16");
        assertThat(resolver.resolve(request(PROXY, "10.10.1.1, 10.10.2.2")).value()).isEqualTo(PROXY);
    }

    @Test
    void untrustedAddressAtTheNinthOrTenthPositionIsStillUsed() { // 10번째에서 정상 판정 = 상한 초과 아님
        ClientIpResolver resolver = resolver(PROXY, "10.10.0.0/16");
        assertThat(resolver.resolve(request(PROXY, chain(CLIENT, 8))).value()).isEqualTo(CLIENT);  // 오른쪽 9번째
        assertThat(resolver.resolve(request(PROXY, chain(CLIENT, 9))).value()).isEqualTo(CLIENT);  // 오른쪽 10번째
    }

    @Test
    void tenTrustedEntriesWithMoreRemainingIsOverTheLimit() {
        ClientIpResolver resolver = resolver(PROXY, "10.10.0.0/16");
        assertThat(resolver.resolve(request(PROXY, chain(CLIENT, 10))).value()).isEqualTo(PROXY); // 11번째 = 초과
        assertThat(resolver.resolve(request(PROXY, String.join(", ", trustedHops(10)))).value())
                .isEqualTo(PROXY); // 정확히 10개 모두 신뢰 = 모두 신뢰
    }

    @Test
    void valuesLeftOfTheDecisionPointDoNotChangeTheKey() { // MB-D050 ④
        ClientIpResolver resolver = resolver(PROXY);
        String expected = resolver.resolve(request(PROXY, CLIENT)).rateLimitSubject();
        for (String left : new String[]{"203.0.113.77", "unknown", "", "1.2.3", "10.247.0.1",
                String.join(", ", Collections.nCopies(500, "203.0.113.5")), "x".repeat(4000)}) {
            assertThat(resolver.resolve(request(PROXY, left + ", " + CLIENT)).rateLimitSubject()).as(left).isEqualTo(expected);
            assertThat(resolver.resolve(request(PROXY, left, CLIENT)).rateLimitSubject()).as(left).isEqualTo(expected);
        }
    }

    // ---- MB-T141: 비정상 헤더 로그

    @Test
    void invalidHeaderWarningHasOnlyTheReason(CapturedOutput output) {
        ClientIpResolver resolver = resolver(PROXY);
        int before = output.getAll().length();
        resolver.resolve(request(PROXY, CLIENT + ", secret-host.example")); // 비정상 값 왼쪽에 IP 리터럴 원문

        String warning = output.getAll().substring(before);
        assertThat(warning).contains("X-Forwarded-For").contains("사유=INVALID_VALUE")
                .doesNotContain("secret-host.example").doesNotContain(CLIENT).doesNotContain(PROXY);
    }

    @Test
    void warningsAreSuppressedPerReasonForSixtySeconds(CapturedOutput output) {
        ClientIpResolver resolver = resolver(PROXY, "10.10.0.0/16");
        for (int i = 0; i < 50; i++) {
            resolver.resolve(request(PROXY, "bad-value"));
        }
        resolver.resolve(request(PROXY, chain(CLIENT, 10))); // 다른 사유(검사 상한)는 따로 한 번 남는다
        assertThat(count(output, "사유=INVALID_VALUE")).isEqualTo(1);
        assertThat(count(output, "사유=HOP_LIMIT")).isEqualTo(1);

        clock.advance(Duration.ofSeconds(59));
        resolver.resolve(request(PROXY, "bad-value"));
        assertThat(count(output, "사유=INVALID_VALUE")).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        resolver.resolve(request(PROXY, "bad-value"));
        assertThat(count(output, "사유=INVALID_VALUE")).isEqualTo(2);
        assertThat(output.getAll()).contains("억제 50건");
    }

    // ---- MB-T144: 다른 모듈용 공개 계약(MB-D053)

    @Test
    void publicContractGivesTheSameSubjectAsTheRequestBasedResolution() {
        ClientIpResolver resolver = resolver(PROXY, "10.10.0.0/16");
        ClientIpApi api = resolver;
        String[][] cases = { // 직접 연결한 주소, X-Forwarded-For 줄들
            {PROXY}, {PROXY, CLIENT}, {PROXY, "203.0.113.1", CLIENT + ", 10.10.1.1"}, {PROXY, "unknown"},
            {"192.0.2.50", CLIENT}, {PROXY, "2001:db8:aa:bb::1"}, {PROXY, "::ffff:198.51.100.23"},
            {"2001:db8:aa:bb::1"}, {"fe80::1%eth0"},
        };
        for (String[] c : cases) {
            String[] lines = Arrays.copyOfRange(c, 1, c.length);
            assertThat(api.rateLimitSubject(c[0], List.of(lines))).as(String.join(" | ", c)).isNotBlank()
                    .isEqualTo(resolver.resolve(request(c[0], lines)).rateLimitSubject());
        }
    }

    @Test
    void publicContractAppliesTrustAndNormalizationRules() {
        ClientIpApi api = resolver(PROXY);

        assertThat(api.rateLimitSubject("192.0.2.50", List.of(CLIENT))).isEqualTo("192.0.2.50"); // 신뢰하지 않는 주소
        assertThat(api.rateLimitSubject(PROXY, List.of("203.0.113.1, " + CLIENT))).isEqualTo(CLIENT);
        assertThat(api.rateLimitSubject(PROXY, List.of("2001:db8:aa:bb::1")))
                .isEqualTo(api.rateLimitSubject(PROXY, List.of("2001:db8:aa:bb:ffff::2")))
                .isNotEqualTo(api.rateLimitSubject(PROXY, List.of("2001:db8:aa:bc::1")));
        assertThat(api.rateLimitSubject(PROXY, List.of("::ffff:198.51.100.23"))).isEqualTo(CLIENT);
    }

    // ---- 도우미

    private static MockHttpServletRequest request(String remoteAddr, String... forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr(remoteAddr);
        for (String value : forwardedFor) {
            request.addHeader("X-Forwarded-For", value);
        }
        return request;
    }

    /** {@code client}의 오른쪽에 신뢰 홉 {@code trusted}개를 둔 목록. */
    private static String chain(String client, int trusted) {
        List<String> items = new ArrayList<>();
        items.add("203.0.113.200");
        items.add(client);
        items.addAll(trustedHops(trusted));
        return String.join(", ", items);
    }

    private static List<String> trustedHops(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "10.10.0." + i).toList();
    }

    private static int count(CapturedOutput output, String text) {
        String all = output.getAll();
        int n = 0;
        for (int i = all.indexOf(text); i >= 0; i = all.indexOf(text, i + 1)) {
            n++;
        }
        return n;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
