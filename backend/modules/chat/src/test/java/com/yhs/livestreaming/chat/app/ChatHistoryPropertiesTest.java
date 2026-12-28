package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** 설정 바인딩: 기본값은 정책 값(CH-D083)이고 잘못된 값이면 기동하지 않는다. */
class ChatHistoryPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ChatHistoryProperties.class)
    static class Config {
    }

    @Test
    void theDefaultIsThePolicyValue() {
        runner.run(context -> assertThat(context.getBean(ChatHistoryProperties.class).fromMaxConcurrent())
                .isEqualTo(4));
    }

    @Test
    void theLimitCanBeChanged() {
        runner.withPropertyValues("chat.history.from-max-concurrent=1").run(context -> assertThat(
                context.getBean(ChatHistoryProperties.class).fromMaxConcurrent()).isEqualTo(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void invalidValuesStopTheStartup(String value) {
        runner.withPropertyValues("chat.history.from-max-concurrent=" + value)
                .run(context -> assertThat(context).hasFailed());
    }
}
