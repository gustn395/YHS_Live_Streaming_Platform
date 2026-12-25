package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** DN-T056: 전달 설정의 기본값은 정책 값(DN-D044, DN-D045)이고 바꿀 수 있으며, 잘못된 값이면 기동하지 않는다. */
class DonationOutboxPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DonationOutboxProperties.class)
    static class Config {
    }

    @Test
    void defaultsAreThePolicyValues() {
        runner.run(context -> assertThat(context.getBean(DonationOutboxProperties.class)).isEqualTo(
                new DonationOutboxProperties(Duration.ofSeconds(2), 50, Duration.ofSeconds(5), Duration.ofMinutes(10),
                        Duration.ofSeconds(10))));
    }

    @Test
    void everyValueIsConfigurable() {
        runner.withPropertyValues("donation.outbox.interval=1s", "donation.outbox.batch-size=3",
                        "donation.outbox.initial-backoff=4s", "donation.outbox.max-backoff=4s",
                        "donation.outbox.max-cycle-time=6s")
                .run(context -> assertThat(context.getBean(DonationOutboxProperties.class)).isEqualTo(
                        new DonationOutboxProperties(Duration.ofSeconds(1), 3, Duration.ofSeconds(4),
                                Duration.ofSeconds(4), Duration.ofSeconds(6))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"interval=0s", "interval=-1s", "batch-size=0", "batch-size=-1", "initial-backoff=0s",
            "initial-backoff=-1s", "max-backoff=4s", "max-cycle-time=0s", "max-cycle-time=-1s"})
    void invalidValuesStopTheStartup(String property) {
        runner.withPropertyValues("donation.outbox." + property).run(context -> assertThat(context).hasFailed());
    }
}
