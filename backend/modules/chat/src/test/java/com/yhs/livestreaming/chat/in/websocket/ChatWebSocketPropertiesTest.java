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
    void heartbeatIntervalDefaultsTo10SecondsAndIsConfigurable() { // CH-D046 (3)
        runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com")
                .run(context -> assertThat(context.getBean(ChatWebSocketProperties.class).heartbeatInterval())
                        .isEqualTo(java.time.Duration.ofSeconds(10)));
        runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com",
                        "chat.websocket.heartbeat-interval=250ms")
                .run(context -> assertThat(context.getBean(ChatWebSocketProperties.class).heartbeatInterval())
                        .isEqualTo(java.time.Duration.ofMillis(250)));
    }

    @Test
    void nonPositiveHeartbeatIntervalFailsStartup() {
        for (String value : new String[] {"0s", "-1s", "100us", "PT9223372036854775807S"}) {
            runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com",
                            "chat.websocket.heartbeat-interval=" + value)
                    .run(context -> assertThat(context).as(value).hasFailed());
        }
    }

    @Test
    void limitsHaveDefaultsAndAreConfigurable() { // CH-D054 (6), CH-D055 (8)
        runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com").run(context -> {
            ChatWebSocketProperties properties = context.getBean(ChatWebSocketProperties.class);
            assertThat(properties.maxSubscriptionsPerConnection()).isEqualTo(20);
            assertThat(properties.maxConnectionsPerIp()).isEqualTo(100);
        });
        runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com",
                "chat.websocket.max-subscriptions-per-connection=2",
                "chat.websocket.max-connections-per-ip=5").run(context -> {
                    ChatWebSocketProperties properties = context.getBean(ChatWebSocketProperties.class);
                    assertThat(properties.maxSubscriptionsPerConnection()).isEqualTo(2);
                    assertThat(properties.maxConnectionsPerIp()).isEqualTo(5);
                });
    }

    @Test
    void invalidLimitsFailStartup() {
        for (String name : new String[] {"max-subscriptions-per-connection", "max-connections-per-ip"}) {
            for (String value : new String[] {"0", "-1", "abc", "2147483648"}) {
                runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com",
                                "chat.websocket." + name + "=" + value)
                        .run(context -> assertThat(context).as(name + "=" + value).hasFailed());
            }
        }
    }

    @Test
    void subscriptionLimitMustAllowTheTwoSubscriptionsOfALoggedInConnection() { // 개인 오류 큐 + 방송 Topic. 2의 허용은 limitsHaveDefaultsAndAreConfigurable
        runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com",
                        "chat.websocket.max-subscriptions-per-connection=1")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("chat.websocket.allowed-origins=https://app.example.com",
                        "chat.websocket.max-connections-per-ip=1") // 연결 수의 최솟값은 그대로 1이다
                .run(context -> assertThat(context).hasNotFailed());
    }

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
    void normalizesIpv6HostToBrowserCompressedForm() { // WHATWG URL: 가장 긴 0 구간(2조각 이상, 같으면 앞쪽)을 ::로, 소문자, 앞자리 0 제거
        runner.withPropertyValues("chat.websocket.allowed-origins=http://[0:0:0:0:0:0:0:1]:5173,http://[::1]:5173,"
                        + "https://[2001:0DB8:0000:0000:0001:0000:0000:0001],https://[2001:db8:0:1::1]:8443,"
                        + "http://[::ffff:192.168.0.1],http://[1:0:0:2:0:0:0:3],http://[1:2:3:4:5:6:7:8]")
                .run(context -> assertThat(context.getBean(ChatWebSocketProperties.class).allowedOrigins())
                        .containsExactly("http://[::1]:5173", "https://[2001:db8::1:0:0:1]",
                                "https://[2001:db8:0:1::1]:8443", "http://[::ffff:c0a8:1]", "http://[1:0:0:2::3]",
                                "http://[1:2:3:4:5:6:7:8]"));
    }

    @Test
    void ipv6WithZoneOrInvalidLiteralFailsStartup() {
        for (String value : new String[] {"http://[fe80::1%25eth0]", "http://[fe80::1%eth0]", "http://[::g]",
            "http://[1:2:3]"}) {
            runner.withPropertyValues("chat.websocket.allowed-origins=" + value)
                    .run(context -> assertThat(context).as(value).hasFailed());
        }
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
