package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * CH-T010(설정 몫): WebSocket 허용 출처 목록(CH-D015 (3)). 값은 http·https scheme + host + 선택적 port만 허용하고,
 * 비었거나 와일드카드·패턴·형식 오류가 있으면 기동에 실패한다. 기본값은 없다.
 */
class ChatWebSocketPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void acceptsSchemeHostAndOptionalPort() {
        runner.withPropertyValues(
                        "chat.websocket.allowed-origins=https://app.example.com,http://localhost:5173,https://[::1]:8443")
                .run(context -> assertThat(context.getBean(ChatWebSocketProperties.class).allowedOrigins())
                        .containsExactlyInAnyOrder("https://app.example.com", "http://localhost:5173",
                                "https://[::1]:8443"));
    }

    @Test
    void normalizesCaseAndDefaultPortToBrowserOriginForm() {
        runner.withPropertyValues("chat.websocket.allowed-origins=HTTPS://App.Example.COM:443,http://Host:80")
                .run(context -> assertThat(context.getBean(ChatWebSocketProperties.class).allowedOrigins())
                        .containsExactlyInAnyOrder("https://app.example.com", "http://host"));
    }

    @Test
    void missingOrEmptyListFailsStartup() {
        runner.run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("chat.websocket.allowed-origins=").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("chat.websocket.allowed-origins= , ")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void wildcardPatternAndMalformedValuesFailStartup() {
        String[] invalid = {
            "*",
            "https://*.example.com",
            "https://app.example.com:*",
            "null",
            "app.example.com",
            "ftp://app.example.com",
            "ws://app.example.com",
            "https://",
            "https://app.example.com/",
            "https://app.example.com/path",
            "https://app.example.com?x=1",
            "https://app.example.com#frag",
            "https://user:pw@app.example.com",
            "https://user@app.example.com",
            "https://app.example.com:0",
            "https://app.example.com:70000",
            "https://app.example.com:abc",
            "https://app.example.com, ",
        };
        for (String value : invalid) {
            runner.withPropertyValues("chat.websocket.allowed-origins=" + value)
                    .run(context -> assertThat(context).as(value).hasFailed());
        }
    }

    @Test
    void oneInvalidEntryFailsWholeList() {
        runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com,https://*.example.com")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ChatWebSocketProperties.class)
    static class PropertiesConfig {
    }
}
