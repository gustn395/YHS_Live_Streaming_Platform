package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.chat.in.websocket.ChatConnectionLimiter.Slot;
import com.yhs.livestreaming.member.app.api.ClientIpApi;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** CH-T051(핸드셰이크 몫): 상한이면 429, 101로 끝나지 않은 핸드셰이크는 자리를 바로 반환한다(CH-D055 (2)·(3)·(5)). */
class ChatConnectionLimitInterceptorTest {

    private static final String IP = "198.51.100.23";

    /** 판정 규칙은 member 몫이라 여기서는 받은 값을 그대로 이어 붙인다. */
    private final ClientIpApi clientIp = (remote, forwarded) -> forwarded.isEmpty() ? remote : remote + forwarded;

    private final ChatLimitWarnings warnings = new ChatLimitWarnings(Clock.systemUTC());
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private ChatConnectionLimiter limiter;
    private ChatConnectionLimitInterceptor interceptor;

    @BeforeEach
    void setUp() {
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
        limiter = new ChatConnectionLimiter(1, scheduler, Duration.ofMinutes(5), warnings);
        interceptor = new ChatConnectionLimitInterceptor(limiter, clientIp, warnings);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdown();
    }

    private final class Handshake {

        private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ws/chat");
        private final MockHttpServletResponse response = new MockHttpServletResponse();
        private final Map<String, Object> attributes = new HashMap<>();

        private Handshake(String... forwardedFor) {
            request.setRemoteAddr(IP);
            List.of(forwardedFor).forEach(line -> request.addHeader("X-Forwarded-For", line));
        }

        private boolean before() {
            return interceptor.beforeHandshake(new ServletServerHttpRequest(request),
                    new ServletServerHttpResponse(response), null, attributes);
        }

        private void after(int status, Exception failure) {
            response.setStatus(status);
            interceptor.afterHandshake(new ServletServerHttpRequest(request), new ServletServerHttpResponse(response),
                    null, failure);
        }
    }

    @Test
    void handshakeBeyondTheLimitIsRejectedWith429() {
        assertThat(new Handshake().before()).isTrue();

        Handshake rejected = new Handshake();
        assertThat(rejected.before()).isFalse();
        assertThat(rejected.response.getStatus()).isEqualTo(429);
        assertThat(rejected.attributes).isEmpty();
        assertThat(limiter.inUse(IP)).isEqualTo(1);
    }

    @Test
    void everyForwardedForLineIsPassedInArrivalOrder() {
        assertThat(new Handshake("203.0.113.1", "203.0.113.2, 10.0.0.1").before()).isTrue();

        assertThat(limiter.inUse(IP + "[203.0.113.1, 203.0.113.2, 10.0.0.1]")).isEqualTo(1);
    }

    @Test
    void upgradedHandshakeKeepsTheSlotAndWaitsForTheConnection() {
        Handshake handshake = new Handshake();
        handshake.before();
        handshake.after(101, null);

        assertThat(limiter.inUse(IP)).isEqualTo(1);
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).hasSize(1);
        assertThat(handshake.attributes.get(ChatConnectionLimitInterceptor.SLOT)).isInstanceOf(Slot.class);
    }

    @Test
    void handshakeEndingWithoutUpgradeReleasesTheSlotEvenWithoutAnException() { // 예: 잘못된 Upgrade 요청(400)
        Handshake handshake = new Handshake();
        handshake.before();
        assertThat(limiter.inUse(IP)).isEqualTo(1);

        handshake.after(400, null);
        handshake.after(400, null); // 프레임워크가 두 번 알려도 한 번만 반환한다

        assertThat(limiter.trackedSubjects()).isZero();
    }

    @Test
    void handshakeFailureReleasesTheSlotEvenIfTheStatusWasAlreadySet() {
        Handshake handshake = new Handshake();
        handshake.before();
        assertThat(limiter.inUse(IP)).isEqualTo(1);

        handshake.after(101, new IllegalStateException("x"));

        assertThat(limiter.trackedSubjects()).isZero();
    }
}
