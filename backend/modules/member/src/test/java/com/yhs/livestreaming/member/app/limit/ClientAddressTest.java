package com.yhs.livestreaming.member.app.limit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** MB-T139·MB-T136: 클라이언트 IP 파싱·정규화와 제한 키 단위(MB-D050 ⑤, MB-D052). */
class ClientAddressTest {

    @ParameterizedTest
    @ValueSource(strings = {"203.0.113.7", "0.0.0.0", "255.255.255.255", "10.0.0.1"})
    void strictDottedDecimalIpv4IsAccepted(String literal) {
        assertThat(ClientAddress.parse(literal)).map(ClientAddress::value).hasValue(literal);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "1.2.3", "1.2", "1", "16909060",            // 축약·정수 표기
            "010.0.0.1", "1.02.3.4", "00.0.0.0",        // 앞자리 0(8진 해석 가능)
            "0x7f.0.0.1", "0x7f000001",                 // 16진
            "256.0.0.1", "1.2.3.4.5", "1..2.3", " 1.2.3.4", "1.2.3.4 ", // 범위·형식
            "1.2.3.4:80", "[::1]", "[::1]:443", "fe80::1%eth0", "fe80::1%1", // 포트·괄호·zone
            "", "unknown", "localhost", "example.com", "_hidden", // 이름(조회하지 않고 거부)
            "::ffff:1.2.3", "::ffff:010.0.0.1", "::ffff:0x7f.0.0.1", "64:ff9b::1.2.3", // IPv6 안 IPv4도 엄격
            ":::", "1:2:3:4:5:6:7:8:9", "12345::1", "g::1"})
    void ambiguousOrNonLiteralValuesAreRejected(String literal) {
        assertThat(ClientAddress.parse(literal)).isEmpty();
    }

    @Test
    void nullIsRejected() {
        assertThat(ClientAddress.parse(null)).isEmpty();
    }

    @Test
    void ipv4MappedIpv6BecomesTheSameIpv4() {
        assertThat(ClientAddress.parse("::ffff:203.0.113.7")).map(ClientAddress::value).hasValue("203.0.113.7");
        assertThat(ClientAddress.parse("::FFFF:cb00:7107")).map(ClientAddress::value).hasValue("203.0.113.7");
    }

    @Test
    void ipv6SpellingVariantsNormalizeToOneCompressedLowercaseForm() {
        String expected = "2001:db8::1";
        for (String variant : new String[]{"2001:DB8::1", "2001:0db8:0000:0000:0000:0000:0000:0001", "2001:db8:0:0:0:0:0:1"}) {
            assertThat(ClientAddress.parse(variant)).map(ClientAddress::value).hasValue(expected);
        }
        assertThat(ClientAddress.parse("0:0:0:0:0:0:0:1")).map(ClientAddress::value).hasValue("::1");
        assertThat(ClientAddress.parse("2001:db8:0:0:1:0:0:1")).map(ClientAddress::value).hasValue("2001:db8::1:0:0:1");
        assertThat(ClientAddress.parse("64:ff9b::192.0.2.33")).map(ClientAddress::value).hasValue("64:ff9b::c000:221");
    }

    @Test
    void ipv4RateLimitSubjectIsTheWholeAddress() { // MB-D052 ②
        assertThat(ClientAddress.parse("203.0.113.7").orElseThrow().rateLimitSubject()).isEqualTo("203.0.113.7");
    }

    @Test
    void ipv6RateLimitSubjectIsTheSlash64Prefix() { // MB-D052 ②③
        ClientAddress a = ClientAddress.parse("2001:db8:aa:bb:1::1").orElseThrow();
        ClientAddress b = ClientAddress.parse("2001:db8:aa:bb:ffff:ffff:ffff:fffe").orElseThrow();
        ClientAddress other = ClientAddress.parse("2001:db8:aa:bc::1").orElseThrow();

        assertThat(a.rateLimitSubject()).isEqualTo(b.rateLimitSubject()).isEqualTo("2001:db8:aa:bb::/64");
        assertThat(other.rateLimitSubject()).isNotEqualTo(a.rateLimitSubject());
        assertThat(a.value()).isNotEqualTo(b.value()); // 판정용 값은 전체 주소(MB-D050 ⑤)
    }

    @Test
    void remoteAddressFromTheSocketDropsOnlyTheZoneId() { // 직전 홉(소켓 주소)은 zone을 떼고 쓴다
        assertThat(ClientAddress.ofRemote("0:0:0:0:0:0:0:1").value()).isEqualTo("::1");
        assertThat(ClientAddress.ofRemote("fe80:0:0:0:0:0:0:1%5").value()).isEqualTo("fe80::1");
        assertThat(ClientAddress.ofRemote("127.0.0.1").value()).isEqualTo("127.0.0.1");
    }
}
