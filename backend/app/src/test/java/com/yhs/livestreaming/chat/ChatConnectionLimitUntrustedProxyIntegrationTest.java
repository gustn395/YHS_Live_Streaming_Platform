package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.HandshakeRejected;

/** CH-T051 (5)·MB-T144: 신뢰 프록시를 설정하지 않으면(기본값) {@code X-Forwarded-For}를 바꿔도 연결 제한을 우회하지 못한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "chat.websocket.max-connections-per-ip=2")
@AppIntegrationTest
class ChatConnectionLimitUntrustedProxyIntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void changingForwardedForDoesNotBypassTheLimit() {
        RawStompClient first = open("198.51.100.1");
        RawStompClient second = open("198.51.100.2");
        try {
            assertThatThrownBy(() -> open("198.51.100.3")).isInstanceOfSatisfying(HandshakeRejected.class,
                    rejected -> assertThat(rejected.status()).isEqualTo(429));
        } finally {
            first.abort();
            second.abort();
        }
    }

    private RawStompClient open(String forwardedFor) {
        return RawStompClient.open(port, ChatSendFixtures.ORIGIN, null, Map.of("X-Forwarded-For", forwardedFor));
    }
}
