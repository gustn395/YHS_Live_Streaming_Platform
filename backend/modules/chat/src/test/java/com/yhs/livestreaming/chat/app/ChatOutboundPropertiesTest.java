package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** CH-T052 (6)의 설정 몫: 과부하 보호 설정의 기본값·단위·기동 검증(CH-D062, CH-D064). */
class ChatOutboundPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaults() {
        runner.run(context -> {
            ChatOutboundProperties properties = context.getBean(ChatOutboundProperties.class);
            assertThat(properties.sendRejectThreshold()).isEqualTo(50_000);
            assertThat(properties.queueCapacity()).isEqualTo(100_000);
            assertThat(properties.sessionBufferBytes()).isEqualTo(131_072);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"64KB", "65536B", "65536"}) // 1KB = 1,024byte, 단위가 없으면 byte
    void bufferSizeUnits(String value) {
        runner.withPropertyValues("chat.outbound.session-buffer-size=" + value).run(context -> assertThat(
                context.getBean(ChatOutboundProperties.class).sessionBufferBytes()).isEqualTo(65_536));
    }

    @Test
    void smallestValuesAreAccepted() {
        runner.withPropertyValues("chat.outbound.send-reject-threshold=1", "chat.outbound.queue-capacity=2",
                "chat.outbound.session-buffer-size=1B").run(context -> {
                    ChatOutboundProperties properties = context.getBean(ChatOutboundProperties.class);
                    assertThat(properties.sendRejectThreshold()).isEqualTo(1);
                    assertThat(properties.queueCapacity()).isEqualTo(2);
                    assertThat(properties.sessionBufferBytes()).isEqualTo(1);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"send-reject-threshold=0", "send-reject-threshold=-1", "queue-capacity=0",
            "queue-capacity=-1", "queue-capacity=2147483648", "send-reject-threshold=100000", // 최종 상한(기본값)과 같다
            "send-reject-threshold=100001", "queue-capacity=50000", "session-buffer-size=0", "session-buffer-size=-1KB",
            "session-buffer-size=2GB"}) // int 최댓값보다 1 크다
    void invalidValuesFailStartup(String property) {
        runner.withPropertyValues("chat.outbound." + property).run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ChatOutboundProperties.class)
    static class PropertiesConfig {
    }
}
