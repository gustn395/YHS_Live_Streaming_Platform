package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** DN-T020: Toss 설정의 기본값과 기동 검증(DN-D018, DN-D019). 오류에 키 값이 없다. */
class TossPaymentsPropertiesTest {

    /** 실제 키가 아닌 테스트 전용 값. */
    static final String FAKE_KEY = "test_gsk_unit0000000000000000fake";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaultsFollowTheDecision() {
        runner.withPropertyValues("toss.payments.secret-key=" + FAKE_KEY).run(context -> {
            assertThat(context).hasNotFailed();
            TossPaymentsProperties properties = context.getBean(TossPaymentsProperties.class);
            assertThat(properties.baseUrl()).isEqualTo(URI.create("https://api.tosspayments.com"));
            assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(3));
            assertThat(properties.confirmReadTimeout()).isEqualTo(Duration.ofSeconds(60));
            assertThat(properties.lookupReadTimeout()).isEqualTo(Duration.ofSeconds(10));
        });
    }

    @Test
    void timeoutsCanBeChanged() {
        runner.withPropertyValues("toss.payments.secret-key=" + FAKE_KEY, "toss.payments.connect-timeout=1s",
                "toss.payments.confirm-read-timeout=2s", "toss.payments.lookup-read-timeout=4s").run(context -> {
            TossPaymentsProperties properties = context.getBean(TossPaymentsProperties.class);
            assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(1));
            assertThat(properties.confirmReadTimeout()).isEqualTo(Duration.ofSeconds(2));
            assertThat(properties.lookupReadTimeout()).isEqualTo(Duration.ofSeconds(4));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:9", "http://LOCALHOST:9", "http://127.0.0.1:9", "http://[::1]:9"})
    void loopbackHttpIsAllowed(String url) {
        runner.withPropertyValues("toss.payments.secret-key=" + FAKE_KEY, "toss.payments.base-url=" + url)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void missingKeyFailsStartup() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(stackTrace(context.getStartupFailure())).contains("TOSS_PAYMENTS_SECRET_KEY");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"live_gsk_unit0000000000000000fake", "test_sk_unit0000000000000000fake",
            "test_gck_unit0000000000000000fake", "test_gsk_", "test_gsk_has:colon", "test_gsk_has space"})
    void otherKeysFailStartupWithoutLeakingTheValue(String key) {
        runner.withPropertyValues("toss.payments.secret-key=" + key).run(context -> {
            assertThat(context).hasFailed();
            String trace = stackTrace(context.getStartupFailure());
            assertThat(trace).contains("TOSS_PAYMENTS_SECRET_KEY");
            // "test_gsk_"는 허용 접두어 안내 문구이기도 해서 값 노출로 보지 않는다
            if (!key.equals("test_gsk_")) {
                assertThat(trace).doesNotContain(key);
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"connect-timeout=0s", "confirm-read-timeout=-1s", "lookup-read-timeout=0s",
            "base-url=http://api.tosspayments.com", "base-url=ftp://127.0.0.1", "base-url=https:///v1",
            "base-url=https://user:pw@api.tosspayments.com"})
    void invalidSettingsFailStartup(String setting) {
        runner.withPropertyValues("toss.payments.secret-key=" + FAKE_KEY, "toss.payments." + setting).run(context -> {
            assertThat(context).hasFailed();
            assertThat(stackTrace(context.getStartupFailure())).doesNotContain(FAKE_KEY);
        });
    }

    @Test
    void toStringMasksTheKey() {
        assertThat(new TossPaymentsProperties(FAKE_KEY, null, null, null, null).toString()).doesNotContain(FAKE_KEY);
    }

    private static String stackTrace(Throwable failure) {
        StringWriter out = new StringWriter();
        failure.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(TossPaymentsProperties.class)
    static class PropertiesConfig {
    }
}
