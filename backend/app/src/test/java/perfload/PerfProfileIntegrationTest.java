package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.admin;
import static testsupport.TestAuthentications.member;

import com.yhs.livestreaming.LiveStreamingApplication;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.time.Duration;
import java.time.Instant;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Collections;
import java.util.List;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * 측정용 프로파일 perf(RF-D012). 관리 포트를 따로 열어 127.0.0.1에만 묶고, 그 포트에서만 health·metrics를 준다. 관리 포트에도 같은
 * 보안 체인이 걸리므로 metrics는 인증된 요청만 받는다(health는 기존대로 공개). 앱 포트에서는
 * 익명·회원·관리자 모두 metrics를 받지 못하고, 인가 규칙(SecurityFilterChain)은 기본 프로파일과 같다. 기본 프로파일 결과(G-D011)는
 * {@code SecurityChainIntegrationTest}·{@code LiveStreamingApplicationTests}가 확인한다.
 */
@SpringBootTest(classes = LiveStreamingApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@AppIntegrationTest
@ActiveProfiles({"test", "perf"})
class PerfProfileIntegrationTest {

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Autowired
    private Environment environment;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private LoginSessionStore loginSessions;

    @Autowired
    private AccessTokenIssuer accessTokenIssuer;

    @Value("${local.server.port}")
    private int appPort;

    @Test
    void managementPortIsSeparateFromAppPort() {
        assertThat(managementPort()).isNotEqualTo(appPort);
    }

    @Test
    void metricsOnManagementPortStillRequireAuthentication() throws Exception {
        // 관리 포트에도 같은 보안 체인이 걸린다. 인가 규칙을 바꾸지 않으므로 익명 요청은 거부된다(RF-D012 (2)·(4)).
        assertThat(httpGet(managementPort(), "/actuator/metrics", null).statusCode()).isEqualTo(401);
    }

    @Test
    void metricsAreServedToAuthenticatedRequestOnLoopbackManagementPort() throws Exception {
        String token = accessToken(7L);

        HttpResponse<String> index = httpGet(managementPort(), "/actuator/metrics", token);
        assertThat(index.statusCode()).isEqualTo(200);
        assertThat(index.body()).contains("hikaricp.connections.active");

        HttpResponse<String> hikari = httpGet(managementPort(), "/actuator/metrics/hikaricp.connections.active", token);
        assertThat(hikari.statusCode()).isEqualTo(200);
    }

    @Test
    void healthIsServedOnManagementPortWithoutDetails() throws Exception {
        HttpResponse<String> health = httpGet(managementPort(), "/actuator/health");

        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"UP\"").doesNotContain("components");
    }

    @Test
    void managementPortRefusesNonLoopbackAddresses() throws Exception {
        List<InetAddress> addresses = nonLoopbackAddresses();
        assumeFalse(addresses.isEmpty(), "이 PC에 비루프백 IPv4 주소가 없어 확인할 수 없다");
        for (InetAddress address : addresses) {
            assertThatThrownBy(() -> {
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(address, managementPort()), 2_000);
                }
            }).as("관리 포트가 %s에서 연결을 받으면 안 된다", address).isInstanceOf(IOException.class);
        }
    }

    @Test
    void appPortDoesNotServeMetricsToAnonymous() throws Exception {
        assertThat(httpGet(appPort, "/actuator/metrics").statusCode()).isEqualTo(401);
        assertThat(httpGet(appPort, "/actuator/metrics/hikaricp.connections.active").statusCode()).isEqualTo(401);
    }

    @Test
    void appPortDoesNotServeMetricsToAuthenticatedMemberOrAdmin() throws Exception {
        mockMvc.perform(get("/actuator/metrics").with(member(42L))).andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/metrics/hikaricp.connections.active").with(member(42L)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/metrics").with(admin(1L))).andExpect(status().isNotFound());
    }

    @Test
    void hibernateStatisticsAreEnabled() {
        assertThat(entityManagerFactory.unwrap(SessionFactory.class).getStatistics().isStatisticsEnabled()).isTrue();
    }

    private int managementPort() {
        Integer port = environment.getProperty("local.management.port", Integer.class);
        assertThat(port).as("perf 프로파일은 관리 포트를 따로 연다").isNotNull();
        return port;
    }

    private HttpResponse<String> httpGet(int port, String path) throws Exception {
        return httpGet(port, path, null);
    }

    private HttpResponse<String> httpGet(int port, String path, String accessToken) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
        if (accessToken != null) {
            request.header("Cookie", AuthCookieNames.ACCESS_TOKEN + "=" + accessToken);
        }
        return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 실제 로그인 세션과 Access Token(측정 도구의 서버 실행기와 같은 방식). 인증 정책은 그대로 거친다. */
    private String accessToken(long memberId) {
        String sid = ("Perf" + memberId + "Sid" + "x".repeat(48)).substring(0, 43);
        Instant expiresAt = Instant.now().plus(Duration.ofHours(1));
        loginSessions.create(new NewLoginSession(sid, memberId, "%064x".formatted(memberId), expiresAt));
        return accessTokenIssuer.issue(memberId, "USER", sid, expiresAt).value();
    }

    private static List<InetAddress> nonLoopbackAddresses() throws SocketException {
        return Collections.list(NetworkInterface.getNetworkInterfaces()).stream()
                .filter(PerfProfileIntegrationTest::isUp)
                .flatMap(networkInterface -> Collections.list(networkInterface.getInetAddresses()).stream())
                .filter(address -> address instanceof Inet4Address && !address.isLoopbackAddress()
                        && !address.isLinkLocalAddress())
                .toList();
    }

    private static boolean isUp(NetworkInterface networkInterface) {
        try {
            return networkInterface.isUp() && !networkInterface.isLoopback();
        } catch (SocketException ex) {
            return false;
        }
    }
}
