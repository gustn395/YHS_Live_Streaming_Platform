package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** DN-T063·T069: 추가 조회의 최소 간격(DN-D055 (4))과 동시 처리 한도(DN-D060) 설정. */
class DonationWebhookPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DonationWebhookProperties.class)
    static class Config {
    }

    @Test
    void theDefaultIsThePolicyValue() {
        runner.run(context -> assertThat(context.getBean(DonationWebhookProperties.class))
                .isEqualTo(new DonationWebhookProperties(Duration.ofMinutes(10), 2)));
    }

    /** 재시도 기한(24시간) 이상이면 실패한 조회를 한 번도 다시 시도하지 못한다. */
    @ParameterizedTest
    @ValueSource(strings = {"0s", "-1s", "999ns", "24h"})
    void invalidValuesStopTheStartup(String interval) {
        runner.withPropertyValues("donation.webhook.lookup-interval=" + interval)
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void aLimitThatRejectsEverythingStopsTheStartup(String limit) {
        runner.withPropertyValues("donation.webhook.max-concurrent=" + limit)
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1s", "23h"})
    void validValuesAreUsed(String interval) {
        runner.withPropertyValues("donation.webhook.lookup-interval=" + interval)
                .run(context -> assertThat(context).hasNotFailed());
    }
}
