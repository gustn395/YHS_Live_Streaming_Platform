package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** CH-T028(설정 몫): 만료 삭제 설정의 기본값과 허용 범위(CH-D050 (4)·CH-D051 (2)·CH-D052). 벗어나면 기동에 실패한다. */
class ChatRetentionCleanupPropertiesTest {

    private static final String PREFIX = "chat.retention.cleanup.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaults() {
        runner.run(context -> assertThat(context.getBean(ChatRetentionCleanupProperties.class))
                .isEqualTo(new ChatRetentionCleanupProperties(true, "0 0 4 * * *", 1000, Duration.ofMinutes(1), 3)));
    }

    @Test
    void boundaryValuesAreAccepted() {
        runner.withPropertyValues(PREFIX + "enabled=false", PREFIX + "cron=0 30 5 * * *", PREFIX + "batch-size=1",
                        PREFIX + "retry-interval=1ms", PREFIX + "max-retries=0")
                .run(context -> assertThat(context.getBean(ChatRetentionCleanupProperties.class)).isEqualTo(
                        new ChatRetentionCleanupProperties(false, "0 30 5 * * *", 1, Duration.ofMillis(1), 0)));
        runner.withPropertyValues(PREFIX + "batch-size=10000", PREFIX + "retry-interval=1h", PREFIX + "max-retries=10")
                .run(context -> assertThat(context).hasNotFailed());
    }

    /** 운영에서 바꾸는 방법(환경변수, backend/README.md 4장)으로 실제 바인딩된다. */
    @Test
    void bindsFromEnvironmentVariables() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment", Map.of(
                "CHAT_RETENTION_CLEANUP_ENABLED", "false", "CHAT_RETENTION_CLEANUP_CRON", "0 0 5 * * *",
                "CHAT_RETENTION_CLEANUP_BATCHSIZE", "500", "CHAT_RETENTION_CLEANUP_RETRYINTERVAL", "2m",
                "CHAT_RETENTION_CLEANUP_MAXRETRIES", "2")));

        assertThat(Binder.get(environment).bind("chat.retention.cleanup", ChatRetentionCleanupProperties.class).get())
                .isEqualTo(new ChatRetentionCleanupProperties(false, "0 0 5 * * *", 500, Duration.ofMinutes(2), 2));
    }

    /** 2월 30일은 문법은 맞지만 실행 시각이 없다. {@code -}는 Spring의 cron 끄기 표시지만 끄는 방법은 enabled 하나만 둔다. */
    @ParameterizedTest
    @ValueSource(strings = {"cron=", "cron=-", "cron=every day", "cron=0 0 25 * * *", "cron=0 0 4 30 2 *",
            "batch-size=0", "batch-size=-1", "batch-size=10001", "retry-interval=0s", "retry-interval=-1s",
            "retry-interval=3600001ms", "max-retries=-1", "max-retries=11"})
    void invalidValueFailsStartupEvenWhenDisabled(String invalid) {
        runner.withPropertyValues(PREFIX + invalid).run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues(PREFIX + "enabled=false", PREFIX + invalid)
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ChatRetentionCleanupProperties.class)
    static class PropertiesConfig {
    }
}
