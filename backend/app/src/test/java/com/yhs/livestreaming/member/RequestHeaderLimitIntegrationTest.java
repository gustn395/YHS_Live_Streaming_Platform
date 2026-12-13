package com.yhs.livestreaming.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.unit.DataSize;
import testsupport.AppIntegrationTest;

/**
 * MB-T142: X-Forwarded-For 길이는 따로 자르지 않고 내장 Tomcat 요청 헤더 상한에 맡긴다(MB-D050 ⑥). 실제 상한 값을 확인하고,
 * 넘는 요청은 애플리케이션(제한 카운터)에 닿기 전에 400으로 끝나는지 실제 포트로 본다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "member.client-ip.trusted-proxies=127.0.0.1/32,::1/128")
@AppIntegrationTest
class RequestHeaderLimitIntegrationTest {

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private ServerProperties server;

    @Autowired
    private StringRedisTemplate redis;

    @AfterEach
    void cleanUp() {
        redis.delete(redis.keys("*"));
    }

    @Test
    void effectiveHeaderLimitIsTheBootDefault() {
        assertThat(server.getMaxHttpRequestHeaderSize()).isEqualTo(DataSize.ofKilobytes(8));
    }

    @Test
    void oversizedForwardedForIsRejectedBeforeTheRateLimitCounter() throws Exception {
        String huge = String.join(", ", java.util.Collections.nCopies(1000, "203.0.113.5")) + ", 198.51.100.23";
        assertThat(huge.length()).isGreaterThan(8 * 1024);

        HttpResponse<String> response = httpClient.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/auth/oauth2/authorization/google"))
                .header("X-Forwarded-For", huge).GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(redis.keys("ratelimit:*")).isEmpty();
    }

    @Test
    void forwardedForWithinTheLimitReachesTheCounter() throws Exception { // 대조군: 같은 경로가 상한 안에서는 카운터에 닿는다
        HttpResponse<String> response = httpClient.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/auth/oauth2/authorization/google"))
                .header("X-Forwarded-For", "198.51.100.23").GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isNotEqualTo(400);
        assertThat(redis.keys("ratelimit:oauth-start:*")).hasSize(1);
    }
}
