package com.yhs.livestreaming.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import testsupport.AppIntegrationTest;

/**
 * GL-T027: 보안 체인 순서 회귀(RF-02 F09). 순서 숫자는 각 모듈 구성에 두고(member OAuth {@code HIGHEST_PRECEDENCE+100}, streaming
 * MediaMTX {@code +110}, donation Webhook {@code +120}, 녹화 Hook {@code +130}), global 기본 체인은 순서를 두지 않아 마지막이다. 요청은 첫 번째로 맞는 체인 하나만 지나므로, 순서가 바뀌면
 * 모듈 전용 경로가 global 체인(쿠키 인증·CSRF)으로 가거나 일반 경로가 모듈 체인으로 간다.
 */
@SpringBootTest
@AppIntegrationTest
class SecurityFilterChainOrderIntegrationTest {

    private static final String OAUTH_START = "/api/v1/auth/oauth2/authorization/google";
    private static final String OAUTH_CALLBACK = "/api/v1/auth/oauth2/code/google";
    private static final String MEDIAMTX_AUTH = "/internal/streaming/mediamtx/auth";
    private static final String MEDIAMTX_SIGNAL = "/internal/streaming/mediamtx/signals";

    private static final String DONATION_WEBHOOK = "/api/v1/donations/webhooks/toss";
    private static final String RECORDING_HOOK = "/internal/recording/mediamtx/segments";

    @Autowired
    private FilterChainProxy filterChainProxy;

    @Test
    void chainsAreOrderedMemberOAuthThenMediaMtxThenDonationWebhookThenRecordingHookThenGlobal() {
        List<SecurityFilterChain> chains = filterChainProxy.getFilterChains();

        assertThat(chains).hasSize(5);
        assertThat(matches(chains.get(0), "GET", OAUTH_START)).isTrue();
        assertThat(matches(chains.get(1), "POST", MEDIAMTX_AUTH)).isTrue();
        assertThat(matches(chains.get(2), "POST", DONATION_WEBHOOK)).isTrue();
        assertThat(matches(chains.get(3), "POST", RECORDING_HOOK)).isTrue();
        assertThat(matches(chains.get(4), "GET", "/api/v1/broadcasts")).as("global 기본 체인은 모든 요청을 받는다").isTrue();
    }

    @Test
    void representativePathsReachTheirOwnChain() {
        List<SecurityFilterChain> chains = filterChainProxy.getFilterChains();

        assertThat(firstMatch(chains, "GET", OAUTH_START)).isZero();
        assertThat(firstMatch(chains, "GET", OAUTH_CALLBACK)).isZero();
        assertThat(firstMatch(chains, "POST", MEDIAMTX_AUTH)).isEqualTo(1);
        assertThat(firstMatch(chains, "POST", MEDIAMTX_SIGNAL)).isEqualTo(1);
        assertThat(firstMatch(chains, "POST", DONATION_WEBHOOK)).isEqualTo(2);
        assertThat(firstMatch(chains, "POST", RECORDING_HOOK)).isEqualTo(3);
        // 모듈 체인은 경로와 메서드가 모두 맞을 때만 받는다. 나머지는 global 체인이다
        assertThat(firstMatch(chains, "POST", OAUTH_START)).isEqualTo(4);
        assertThat(firstMatch(chains, "GET", MEDIAMTX_AUTH)).isEqualTo(4);
        assertThat(firstMatch(chains, "GET", RECORDING_HOOK)).isEqualTo(4);
        assertThat(firstMatch(chains, "POST", RECORDING_HOOK + "/x")).isEqualTo(4);
        assertThat(firstMatch(chains, "GET", DONATION_WEBHOOK)).isEqualTo(4);
        assertThat(firstMatch(chains, "POST", DONATION_WEBHOOK + "/x")).isEqualTo(4);
        assertThat(firstMatch(chains, "POST", "/api/v1/donations/orders")).isEqualTo(4);
        // 공개 후원 조회(DN-D015)는 Webhook 체인이 아니라 global 체인의 공개 경로다
        assertThat(firstMatch(chains, "GET", "/api/v1/broadcasts/1/donations")).isEqualTo(4);
        assertThat(firstMatch(chains, "GET", "/api/v1/broadcasts/1/donations/summary")).isEqualTo(4);
        assertThat(firstMatch(chains, "POST", "/api/v1/auth/login")).isEqualTo(4);
        assertThat(firstMatch(chains, "GET", "/actuator/health")).isEqualTo(4);
    }

    private static int firstMatch(List<SecurityFilterChain> chains, String method, String path) {
        for (int i = 0; i < chains.size(); i++) {
            if (matches(chains.get(i), method, path)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean matches(SecurityFilterChain chain, String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        return chain.matches(request);
    }
}
