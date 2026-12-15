package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** CH-T048: 보관기간 설정(CH-D013 (1)). 기본 30일이고, 0이거나 음수이면 기동에 실패한다. */
class ChatRetentionPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaultsToThirtyDays() {
        runner.run(context -> assertThat(context.getBean(ChatRetentionProperties.class).period())
                .isEqualTo(Duration.ofDays(30)));
    }

    @Test
    void periodCanBeSet() {
        runner.withPropertyValues("chat.retention.period=7d")
                .run(context -> assertThat(context.getBean(ChatRetentionProperties.class).period())
                        .isEqualTo(Duration.ofDays(7)));
    }

    @Test
    void zeroOrNegativePeriodFailsStartup() {
        for (String invalid : new String[] {"chat.retention.period=0s", "chat.retention.period=-1d",
                "chat.retention.period=-1us"}) {
            runner.withPropertyValues(invalid).run(context -> assertThat(context).hasFailed());
        }
    }

    @Test
    void expiryCutoffSubtractsPeriodAndTruncatesToMicros() { // CH-D013 (2): 조회와 삭제가 같은 계산을 쓴다
        assertThat(new ChatRetentionProperties(Duration.ofDays(7))
                .expiryCutoff(Instant.parse("2026-12-15T00:00:00.123456789Z")))
                .isEqualTo(Instant.parse("2026-12-08T00:00:00.123456Z"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ChatRetentionProperties.class)
    static class PropertiesConfig {
    }
}
