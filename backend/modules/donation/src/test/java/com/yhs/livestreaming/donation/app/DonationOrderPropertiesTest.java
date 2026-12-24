package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** 설정 바인딩: 기본값은 정책 값(DN-D020 (1), DN-D022 (1))이고 잘못된 값이면 기동하지 않는다. */
class DonationOrderPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DonationOrderProperties.class)
    static class Config {
    }

    @Test
    void defaultsAreThePolicyValues() {
        runner.run(context -> {
            DonationOrderProperties properties = context.getBean(DonationOrderProperties.class);
            assertThat(properties.ttl()).isEqualTo(Duration.ofMinutes(30));
            assertThat(properties.rateLimit().limit()).isEqualTo(10);
            assertThat(properties.rateLimit().window()).isEqualTo(Duration.ofMinutes(10));
        });
    }

    @Test
    void eachValueCanBeChangedOnItsOwn() {
        runner.withPropertyValues("donation.order.rate-limit.limit=3").run(context -> {
            DonationOrderProperties properties = context.getBean(DonationOrderProperties.class);
            assertThat(properties.ttl()).isEqualTo(Duration.ofMinutes(30));
            assertThat(properties.rateLimit().limit()).isEqualTo(3);
            assertThat(properties.rateLimit().window()).isEqualTo(Duration.ofMinutes(10));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"donation.order.ttl=0s", "donation.order.ttl=-1m", "donation.order.rate-limit.limit=0",
            "donation.order.rate-limit.limit=-1", "donation.order.rate-limit.window=0s",
            "donation.order.rate-limit.window=-1s", "donation.order.rate-limit.window=999999ns"})
    void invalidValuesStopTheStartup(String property) {
        runner.withPropertyValues(property).run(context -> assertThat(context).hasFailed());
    }
}
