package com.yhs.livestreaming.member.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.member.app.limit.ClientAddress;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** MB-T140: 신뢰 프록시 대역 설정 검증(MB-D051). */
@ExtendWith(OutputCaptureExtension.class)
class MemberClientIpPropertiesTest {

    private static final String KEY = "member.client-ip.trusted-proxies";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaultIsAnEmptyListThatTrustsNothing() { // MB-D051 ①
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            MemberClientIpProperties props = context.getBean(MemberClientIpProperties.class);
            assertThat(props.trustedProxies()).isEmpty();
            assertThat(props.isTrusted(address("127.0.0.1"))).isFalse();
        });
    }

    @Test
    void literalsAndCidrsAreBoundAndMatchedOnNormalizedBytes() {
        runner.withPropertyValues(KEY + "=127.0.0.1/32,::1/128,10.247.0.0/24,2001:db8::/48,192.0.2.9").run(context -> {
            assertThat(context).hasNotFailed();
            MemberClientIpProperties props = context.getBean(MemberClientIpProperties.class);
            assertThat(props.isTrusted(address("127.0.0.1"))).isTrue();
            assertThat(props.isTrusted(address("127.0.0.2"))).isFalse();
            assertThat(props.isTrusted(address("0:0:0:0:0:0:0:1"))).isTrue();
            assertThat(props.isTrusted(address("10.247.0.255"))).isTrue();
            assertThat(props.isTrusted(address("10.247.1.0"))).isFalse();
            assertThat(props.isTrusted(address("2001:DB8:0:ffff::1"))).isTrue();
            assertThat(props.isTrusted(address("2001:db8:1::1"))).isFalse();
            assertThat(props.isTrusted(address("192.0.2.9"))).isTrue();
            // IPv4-mapped 표기의 주소도 정규화된 IPv4 바이트로 판정한다
            assertThat(props.isTrusted(address("::ffff:10.247.0.3"))).isTrue();
        });
    }

    @Test
    void environmentVariableBindsTheList() { // 실제 환경변수 이름(relaxed binding): MEMBER_CLIENTIP_TRUSTEDPROXIES
        runner.withInitializer(ctx -> ctx.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                                Map.of("MEMBER_CLIENTIP_TRUSTEDPROXIES", "127.0.0.1/32,::1/128"))))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    MemberClientIpProperties props = context.getBean(MemberClientIpProperties.class);
                    assertThat(props.trustedProxies()).containsExactly("127.0.0.1/32", "::1/128");
                    assertThat(props.isTrusted(address("::1"))).isTrue();
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "localhost", "proxy.internal", "10.0.0.0/33", "::/129", "10.0.0.0/-1", "10.0.0.0/", "/8", "10.0.0.0/8/8",
            "010.0.0.0/8", "1.2.3/24", "fe80::1%1/128", "[::1]/128", "0.0.0.0/0", "::/0",
            "::ffff:0:0/96", "::ffff:0.0.0.0/96", // IPv4-mapped 표기로 IPv4 전체 신뢰(MB-D051 ③)
            "::/80", "::/64", "::/1", "::ffff:0:0/95", "0:0:0:0:0:ffff::/90"}) // IPv4-mapped 대역 전체를 포함하는 IPv6 대역
    void unsafeOrMalformedEntriesFailStartup(String entry) { // MB-D051 ②③
        runner.withPropertyValues(KEY + "=" + entry).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void ipv4MappedCidrIsConvertedWithTheRightPrefixLength() { // ::ffff:a.b.c.d/(96+n) == a.b.c.d/n
        runner.withPropertyValues(KEY + "=::ffff:10.247.0.0/120,::ffff:192.0.2.1/128").run(context -> {
            assertThat(context).hasNotFailed();
            MemberClientIpProperties props = context.getBean(MemberClientIpProperties.class);
            assertThat(props.isTrusted(address("10.247.0.200"))).isTrue();   // /24
            assertThat(props.isTrusted(address("10.247.1.1"))).isFalse();
            assertThat(props.isTrusted(address("192.0.2.1"))).isTrue();      // /32
            assertThat(props.isTrusted(address("192.0.2.2"))).isFalse();
        });
        runner.withPropertyValues(KEY + "=::ffff:128.0.0.0/97").run(context -> { // IPv4 /1: /0이 아니므로 허용
            assertThat(context).hasNotFailed();
            MemberClientIpProperties props = context.getBean(MemberClientIpProperties.class);
            assertThat(props.isTrusted(address("200.1.1.1"))).isTrue();
            assertThat(props.isTrusted(address("100.1.1.1"))).isFalse();
        });
    }

    @Test
    void ipv6RangesThatDoNotCoverTheMappedSpaceDoNotMatchIpv4() {
        runner.withPropertyValues(KEY + "=::/97").run(context -> { // ::/97은 ::ffff:0:0/96을 포함하지 않는다
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(MemberClientIpProperties.class).isTrusted(address("0.0.0.1"))).isFalse();
        });
    }

    @Test
    void appliedListIsLoggedAtStartup(CapturedOutput output) { // MB-D051 ④
        runner.withPropertyValues(KEY + "=127.0.0.1/32").run(context -> assertThat(context).hasNotFailed());
        assertThat(output).contains("신뢰 프록시 대역").contains("127.0.0.1/32");
    }

    private static ClientAddress address(String literal) {
        return ClientAddress.parse(literal).orElseThrow();
    }

    @Configuration
    @EnableConfigurationProperties(MemberClientIpProperties.class)
    static class PropertiesConfig {
    }
}
