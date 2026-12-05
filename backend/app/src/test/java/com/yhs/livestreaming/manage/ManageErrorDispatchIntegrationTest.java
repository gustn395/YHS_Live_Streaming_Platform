package com.yhs.livestreaming.manage;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.global.security.manage.ManageErrorPageFilter;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.web.FilterChainProxy;
import testsupport.AppIntegrationTest;
import testsupport.ManageTestEndpoints;

/**
 * BC-T049·G-D022: 관리 경로의 컨테이너 오류(View 렌더링 예외·{@code sendError})가 실제 내장 Tomcat의 ERROR 디스패치를 거쳐
 * 원래 상태 코드의 관리 HTML 오류 화면이 되는지 확인한다(BC-U11: 이전에는 401 빈 본문). 관리 밖 ERROR 디스패치와 직접
 * {@code /error} 요청은 바뀌지 않는다. ERROR 디스패치가 실제로 일어났는지는 ERROR 디스패치에만 걸리는 테스트 필터로 기록한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
@Import({ManageTestEndpoints.class, ManageErrorDispatchIntegrationTest.Probes.class})
class ManageErrorDispatchIntegrationTest {

    private static final String SID = "ErRoRdIsPaTcHtEsTsEsSiOnIdAbCdEfGhIjKlMnOpQ";
    private static final AtomicInteger CREATED_SESSIONS = new AtomicInteger();
    /** ERROR 디스패치의 원래 URI 기록. */
    private static final Queue<String> ERROR_DISPATCHES = new ConcurrentLinkedQueue<>();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ApplicationContext context;

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private String accessCookie;

    @BeforeEach
    void login() {
        Instant expiresAt = Instant.now().plus(Duration.ofDays(7));
        sessions.create(new NewLoginSession(SID, 43L, "f".repeat(64), expiresAt));
        accessCookie = AuthCookieNames.ACCESS_TOKEN + "=" + issuer.issue(43L, "USER", SID, expiresAt).value();
        CREATED_SESSIONS.set(0);
        ERROR_DISPATCHES.clear();
    }

    @AfterEach
    void clean() {
        redis.delete(redis.keys("auth:*"));
    }

    @Test
    void jspRenderingFailureRendersInternalServerErrorPageThroughErrorDispatch() throws Exception {
        HttpResponse<String> response = send(get("/manage/__test/render-failure").header("Cookie", accessCookie));

        assertErrorPage(response, 500);
        assertThat(response.body()).doesNotContain("IllegalStateException").doesNotContain("렌더링 내부 오류")
                .doesNotContainIgnoringCase("exception").doesNotContain("at com.");
        assertThat(ERROR_DISPATCHES).containsExactly("/manage/__test/render-failure");
    }

    @Test
    void containerSendErrorOnManagePathKeepsItsStatusOnErrorPage() throws Exception {
        HttpResponse<String> response = send(get("/manage/__test/send-error").header("Cookie", accessCookie));

        assertErrorPage(response, 409);
        assertThat(ERROR_DISPATCHES).containsExactly("/manage/__test/send-error");
    }

    @Test
    void errorDispatchFromSimilarPathIsNotTreatedAsManage() throws Exception {
        HttpResponse<String> response = send(get("/management/__test/send-error").header("Cookie", accessCookie));

        assertThat(ERROR_DISPATCHES).containsExactly("/management/__test/send-error");
        assertThat(response.body()).doesNotContain("data-layout").doesNotContain("data-error-status");
        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void errorDispatchOutsideManageKeepsExistingBehaviour() throws Exception {
        HttpResponse<String> response = send(get("/test/protected/send-error").header("Cookie", accessCookie));

        assertThat(ERROR_DISPATCHES).containsExactly("/test/protected/send-error");
        assertThat(response.body()).doesNotContain("data-layout").doesNotContain("data-error-status");
        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void directErrorRequestStillRequiresAuthentication() throws Exception {
        HttpResponse<String> response = send(get("/error"));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("\"code\":\"AUTH_UNAUTHENTICATED\"").doesNotContain("data-layout");
    }

    @Test
    void directErrorRequestWithManageLikeHeadersIsNotTheManageErrorPage() throws Exception {
        for (HttpRequest.Builder request : List.of(
                get("/error").header("Cookie", accessCookie),
                get("/error").header("Cookie", accessCookie).header("Accept", "text/html"),
                get("/error?jakarta.servlet.error.request_uri=/manage").header("Cookie", accessCookie))) {
            HttpResponse<String> response = send(request);

            assertThat(response.body()).doesNotContain("data-layout").doesNotContain("data-error-status")
                    .doesNotContainIgnoringCase("exception").doesNotContain("trace");
            assertThat(response.statusCode()).isNotEqualTo(200);
        }
        assertThat(ERROR_DISPATCHES).isEmpty();
    }

    @Test
    void errorPageFilterIsRegisteredOnceOnlyInsideSecurityChain() {
        assertThat(context.getBeansOfType(ManageErrorPageFilter.class)).as("서블릿 필터로 따로 등록되지 않는다").isEmpty();
        FilterChainProxy proxy = context.getBean(FilterChainProxy.class);
        long registered = proxy.getFilterChains().stream()
                .flatMap(chain -> chain.getFilters().stream())
                .filter(ManageErrorPageFilter.class::isInstance)
                .count();
        assertThat(registered).isEqualTo(1);
    }

    private void assertErrorPage(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("data-error-status=\"" + status + "\"");
        // 오류 화면을 겹쳐 그리거나 반복하지 않는다
        assertThat(response.body().split("data-layout=\"manage\"", -1)).hasSize(2);
        assertThat(response.headers().allValues("Set-Cookie")).noneMatch(value -> value.startsWith("JSESSIONID"));
        assertThat(CREATED_SESSIONS.get()).as("서버에서 생성된 HttpSession 수").isZero();
    }

    private HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** ERROR 디스패치 기록 필터와 HttpSession 생성 계수기(테스트 전용). */
    @TestConfiguration(proxyBeanMethods = false)
    static class Probes {

        @Bean
        FilterRegistrationBean<Filter> errorDispatchProbe() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
                Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
                if (request.getDispatcherType() == DispatcherType.ERROR
                        && "/error".equals(((HttpServletRequest) request).getRequestURI())) {
                    ERROR_DISPATCHES.add(String.valueOf(original));
                }
                chain.doFilter(request, response);
            });
            registration.setDispatcherTypes(DispatcherType.ERROR);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }

        @Bean
        HttpSessionListener errorDispatchTestSessionCounter() {
            return new HttpSessionListener() {
                @Override
                public void sessionCreated(HttpSessionEvent event) {
                    CREATED_SESSIONS.incrementAndGet();
                }
            };
        }
    }
}
