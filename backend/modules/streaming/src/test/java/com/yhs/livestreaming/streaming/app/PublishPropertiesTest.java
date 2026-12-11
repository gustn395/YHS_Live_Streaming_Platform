package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * ST-T039 설정 몫: 두 비밀은 기본값이 없고 없거나·비거나·형식이 틀리면 기동에 실패하며(ST-D019 (2)), 오류 메시지·toString에 값이
 * 드러나지 않는다. TTL 기본 300초(ST-D020 (2)), 공개 미디어 주소 기본 https://localhost:8443, API 허용 대역 기본은 ST-D009와 같다.
 */
class PublishPropertiesTest {

    private static final String AUTH = "auth-secret-0123456789abcdefghijk";
    private static final String API = "api-secret-0123456789abcdefghijklm";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    private ApplicationContextRunner withSecrets() {
        return runner.withPropertyValues("streaming.publish.auth-secret=" + AUTH, "streaming.publish.api-secret=" + API);
    }

    @Test
    void defaultsApplyWhenOnlySecretsAreSet() {
        withSecrets().run(context -> {
            PublishProperties properties = context.getBean(PublishProperties.class);
            assertThat(properties.authSecret()).isEqualTo(AUTH);
            assertThat(properties.apiSecret()).isEqualTo(API);
            assertThat(properties.credentialTtl()).isEqualTo(Duration.ofSeconds(300));
            assertThat(properties.mediaPublicBaseUrl()).isEqualTo(URI.create("https://localhost:8443"));
            assertThat(properties.apiAllowedNetworks()).containsExactly("127.0.0.1/32", "::1/128", "10.251.0.0/24");
        });
    }

    @Test
    void valuesCanBeSet() {
        withSecrets().withPropertyValues("streaming.publish.credential-ttl=120s",
                        "streaming.publish.media-public-base-url=https://192.168.0.10:8443",
                        "streaming.publish.api-allowed-networks=127.0.0.1/32,192.168.65.0/24")
                .run(context -> {
                    PublishProperties properties = context.getBean(PublishProperties.class);
                    assertThat(properties.credentialTtl()).isEqualTo(Duration.ofSeconds(120));
                    assertThat(properties.mediaPublicBaseUrl()).isEqualTo(URI.create("https://192.168.0.10:8443"));
                    assertThat(properties.apiAllowedNetworks()).isEqualTo(List.of("127.0.0.1/32", "192.168.65.0/24"));
                });
    }

    @Test
    void missingAuthSecretFailsStartup() {
        runner.withPropertyValues("streaming.publish.api-secret=" + API).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void missingApiSecretFailsStartup() {
        runner.withPropertyValues("streaming.publish.auth-secret=" + AUTH).run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "short-secret-0123456789abcdef", "has space 0123456789abcdefghijklmnop",
            "has:colon-0123456789abcdefghijklmnop", "has@at-0123456789abcdefghijklmnopq", "한글비밀-0123456789abcdefghijklmnop"})
    void malformedAuthSecretFailsStartupWithoutLeakingValue(String secret) {
        runner.withPropertyValues("streaming.publish.auth-secret=" + secret, "streaming.publish.api-secret=" + API)
                .run(context -> {
                    assertThat(context).hasFailed();
                    if (!secret.isBlank()) {
                        assertThat(fullMessage(context.getStartupFailure())).doesNotContain(secret);
                    }
                });
    }

    @Test
    void malformedApiSecretFailsStartupWithoutLeakingValue() {
        String secret = "has:colon-0123456789abcdefghijklmnop";
        runner.withPropertyValues("streaming.publish.auth-secret=" + AUTH, "streaming.publish.api-secret=" + secret)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(fullMessage(context.getStartupFailure())).doesNotContain(secret);
                });
    }

    @Test
    void sameValueForBothSecretsFailsStartup() {
        runner.withPropertyValues("streaming.publish.auth-secret=" + AUTH, "streaming.publish.api-secret=" + AUTH)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(fullMessage(context.getStartupFailure())).doesNotContain(AUTH);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0s", "-1s"})
    void nonPositiveTtlFailsStartup(String ttl) {
        withSecrets().withPropertyValues("streaming.publish.credential-ttl=" + ttl)
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://192.168.0.10:8443", "ftp://localhost", "https:///x", "https://user:pw@localhost:8443",
            "https://localhost:8443/base", "https://localhost:8443?q=1"})
    void invalidMediaPublicBaseUrlFailsStartup(String url) {
        withSecrets().withPropertyValues("streaming.publish.media-public-base-url=" + url)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void plainHttpIsAllowedOnlyForLocalhost() {
        withSecrets().withPropertyValues("streaming.publish.media-public-base-url=http://localhost:8889")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    // ::ffff:127.0.0.1은 Java가 IPv4(4바이트)로 바꾸므로 접두사 상한은 32다(CodeRabbit R1). 기동에서 거부하지 않으면 요청 때 실패한다
    @ValueSource(strings = {"not-a-network", "10.0.0.0/33", "localhost", "::1/129", "::ffff:127.0.0.1/128"})
    void invalidAllowedNetworkFailsStartup(String network) {
        withSecrets().withPropertyValues("streaming.publish.api-allowed-networks=" + network)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void toStringHidesSecrets() {
        withSecrets().run(context -> assertThat(context.getBean(PublishProperties.class).toString())
                .doesNotContain(AUTH).doesNotContain(API));
    }

    @Test
    void apiClientMustBeIpLiteralInsideAllowedNetworks() { // ST-D019 (4)
        withSecrets().run(context -> {
            PublishProperties properties = context.getBean(PublishProperties.class);
            assertThat(properties.allowsApiClient("127.0.0.1")).isTrue();
            assertThat(properties.allowsApiClient("::1")).isTrue();
            assertThat(properties.allowsApiClient("10.251.0.17")).isTrue();
            assertThat(properties.allowsApiClient("10.251.1.17")).isFalse();
            assertThat(properties.allowsApiClient("192.168.0.5")).isFalse();
            assertThat(properties.allowsApiClient("localhost")).isFalse();
            assertThat(properties.allowsApiClient("")).isFalse();
            assertThat(properties.allowsApiClient(null)).isFalse();
        });
    }

    @Test
    void publishUrlIsWhipPathUnderPublicOrigin() { // ST-D007·ST-D022
        withSecrets().withPropertyValues("streaming.publish.media-public-base-url=https://192.168.0.10:8443/")
                .run(context -> assertThat(context.getBean(PublishProperties.class).publishUrl("a".repeat(32)))
                        .isEqualTo("https://192.168.0.10:8443/live/" + "a".repeat(32) + "/whip"));
    }

    @Test
    void playbackUrlIsWhepPathUnderPublicOrigin() { // ST-D031·ST-D022
        withSecrets().withPropertyValues("streaming.publish.media-public-base-url=https://192.168.0.10:8443/")
                .run(context -> assertThat(context.getBean(PublishProperties.class).playbackUrl("a".repeat(32)))
                        .isEqualTo("https://192.168.0.10:8443/live/" + "a".repeat(32) + "/whep"));
    }

    private static String fullMessage(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            messages.append(t).append('\n');
        }
        return messages.toString();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(PublishProperties.class)
    static class PropertiesConfig {
    }
}
