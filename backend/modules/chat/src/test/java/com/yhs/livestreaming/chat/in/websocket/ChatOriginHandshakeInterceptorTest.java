package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * CH-T010(핸드셰이크 몫): Origin 허용 목록 정확히 일치(CH-D015 (3)). Spring 기본 동작(Origin 없음·같은 출처는 통과)에 기대지 않는다.
 * 목록에 없으면 같은 출처라도 거부하고, Origin 없음·{@code null}·형식 오류·여러 값도 거부한다(403).
 */
class ChatOriginHandshakeInterceptorTest {

    private final ChatOriginHandshakeInterceptor interceptor = new ChatOriginHandshakeInterceptor(
            new ChatWebSocketProperties(List.of("https://app.example.com", "http://localhost:5173"), null, null, null));

    private final MockHttpServletResponse servletResponse = new MockHttpServletResponse();

    private boolean handshake(MockHttpServletRequest request) {
        return interceptor.beforeHandshake(new ServletServerHttpRequest(request),
                new ServletServerHttpResponse(servletResponse), null, new HashMap<>());
    }

    private static MockHttpServletRequest request(String... origins) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ws/chat");
        request.setScheme("https");
        request.setServerName("app.example.com");
        request.setServerPort(443);
        for (String origin : origins) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    @Test
    void allowedOriginPasses() {
        assertThat(handshake(request("https://app.example.com"))).isTrue();
        assertThat(handshake(request("http://localhost:5173"))).isTrue();
    }

    @Test
    void sameOriginNotInListIsRejected() {
        MockHttpServletRequest sameOrigin = request("https://api.example.com");
        sameOrigin.setServerName("api.example.com");

        assertThat(handshake(sameOrigin)).isFalse();
        assertThat(servletResponse.getStatus()).isEqualTo(403);
    }

    @Test
    void missingOriginIsRejected() {
        assertThat(handshake(request())).isFalse();
        assertThat(servletResponse.getStatus()).isEqualTo(403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "", "https://app.example.com/", "https://app.example.com:8443",
            "http://app.example.com", "https://evil.example.com", "https://app.example.com.evil.com", "*"})
    void originOutsideListOrMalformedIsRejected(String origin) {
        assertThat(handshake(request(origin))).isFalse();
        assertThat(servletResponse.getStatus()).isEqualTo(403);
    }

    @ParameterizedTest // 정규화하면 같아지는 값도 글자가 다르면 거부한다(정확히 일치, 설정값만 정규화)
    @ValueSource(strings = {"HTTPS://APP.EXAMPLE.COM", "https://App.Example.com", "https://app.example.com:443",
            "HTTP://LOCALHOST:5173", "http://LocalHost:5173"})
    void originMatchingOnlyAfterNormalizationIsRejected(String origin) {
        assertThat(handshake(request(origin))).isFalse();
        assertThat(servletResponse.getStatus()).isEqualTo(403);
    }

    @Test
    void multipleOriginValuesAreRejected() {
        assertThat(handshake(request("https://app.example.com", "https://evil.example.com"))).isFalse();
        assertThat(handshake(request("https://app.example.com, https://app.example.com"))).isFalse();
    }
}
