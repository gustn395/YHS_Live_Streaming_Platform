package com.yhs.livestreaming.global.security;

import jakarta.servlet.DispatcherType;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import com.yhs.livestreaming.global.auth.LoginSessionVerifier;
import com.yhs.livestreaming.global.security.csrf.SpaCsrfTokenRequestHandler;
import com.yhs.livestreaming.global.security.jwt.AccessTokenAuthenticationFilter;
import com.yhs.livestreaming.global.security.jwt.AccessTokenVerifier;
import com.yhs.livestreaming.global.security.manage.ManageErrorDispatchMatcher;
import com.yhs.livestreaming.global.security.manage.ManageErrorPageFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * 앱 전체의 기본 보안 체인(G-D004, G-D005, G-D011).
 * <ul>
 *     <li>stateless: 세션을 만들지 않는다. 폼 로그인·HTTP Basic·로그아웃 필터는 쓰지 않는다.</li>
 *     <li>공개 경로: {@code /actuator/health}와 각 모듈이 {@link PublicEndpointContributor}로 등록한 경로. 나머지는 인증 필요.</li>
 *     <li>관리자 경로 {@code /api/v1/admin/**}: {@code ROLE_ADMIN}만(G-D017). 공개 경로 뒤·나머지 인증 앞에 두며, 공개 경로와 겹치지
 *     않는다. global은 경로와 역할 이름 문자열만 알고 도메인 모듈 타입에 의존하지 않는다.</li>
 *     <li>CSRF: SPA 이중 제출({@code XSRF-TOKEN} 쿠키 + {@code X-XSRF-TOKEN} 헤더)로 켠다(G-D014). 쿠키 인증은 이 보호가
 *     켜진 상태에서만 쓴다(G-D005).</li>
 *     <li>401·403은 ProblemDetail로 응답한다(G-D003). 관리 화면 경로 {@code /manage/**}는 MVC 예외 처리기의
 *     {@code ManageExceptionResolver}가 로그인 리다이렉트·HTML 오류 화면으로 바꾼다(G-D021).</li>
 *     <li>JSP View: 서버가 {@code /WEB-INF/views/**}로 forward한 요청(FORWARD 디스패치)만 허용한다. 내장 Tomcat은 forward에도
 *     인가 필터를 다시 적용하므로, 없으면 원래 요청에서 이미 인가된 화면이나 오류 화면이 401이 된다. 클라이언트가 직접 보낸
 *     요청(REQUEST 디스패치)은 이 규칙에 걸리지 않는다(BC-D036·BC-D037).</li>
 *     <li>관리 화면 컨테이너 오류: 원래 요청이 관리 경로인 ERROR 디스패치({@code /error})만 허용하고, 같은 매처로 인가 필터 뒤의
 *     {@link ManageErrorPageFilter}가 관리 HTML 오류 화면으로 응답한다. stateless 체인은 ERROR 디스패치에서 인증을 복원하지 않아,
 *     없으면 View 렌더링 예외가 401 빈 본문이 된다. 그 처리 중 오류 화면 JSP로 가는 내부 렌더링(내장 Tomcat에서 ERROR로 보임)의
 *     허용 조건도 이 매처가 갖는다. 직접 요청한 {@code /error}와 관리 밖 ERROR 디스패치는 바뀌지 않는다(G-D022).</li>
 * </ul>
 * Access 쿠키 인증 필터({@link AccessTokenAuthenticationFilter})는 익명 인증 필터 앞에 둔다(MB-D012).
 */
@Configuration(proxyBeanMethods = false)
public class GlobalSecurityConfig {

    /** 관리자 경로(G-D017). */
    static final String ADMIN_PATHS = "/api/v1/admin/**";
    /** 서버 내부 forward로만 렌더링하는 JSP 위치(BC-D037). */
    static final String JSP_VIEWS = "/WEB-INF/views/**";
    /** 관리자 역할 이름(G-D017). 인증 필터가 Access Token {@code role}로 {@code ROLE_<role>} 권한을 부여한다. */
    static final String ADMIN_ROLE = "ADMIN";

    @Bean
    SecurityFilterChain globalSecurityFilterChain(
            HttpSecurity http,
            ObjectProvider<PublicEndpointContributor> contributors,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver,
            CookieCsrfTokenRepository csrfTokenRepository,
            AccessTokenVerifier accessTokenVerifier,
            LoginSessionVerifier loginSessionVerifier) throws Exception {
        List<PublicEndpoint> publicEndpoints = contributors.orderedStream()
                .flatMap(contributor -> contributor.publicEndpoints().stream())
                .toList();
        // permitAll과 인증 필터의 장애 처리(G-D018)가 같은 매처(메서드 포함)를 쓴다
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        List<RequestMatcher> publicMatchers = new ArrayList<>();
        publicMatchers.add(paths.matcher(HttpMethod.GET, "/actuator/health"));
        publicMatchers.add(paths.matcher(HttpMethod.GET, "/actuator/health/**"));
        for (PublicEndpoint endpoint : publicEndpoints) {
            publicMatchers.add(paths.matcher(endpoint.method(), endpoint.pattern()));
        }
        RequestMatcher publicRequests = new OrRequestMatcher(publicMatchers);
        RequestMatcher jspViewForwards = new AndRequestMatcher(
                new DispatcherTypeRequestMatcher(DispatcherType.FORWARD), paths.matcher(JSP_VIEWS));
        // G-D022: 인가 허용과 오류 화면 처리가 같은 매처를 쓴다(오류 View 내부 렌더링 조건도 매처 안, (5))
        ManageErrorDispatchMatcher manageErrorDispatches = new ManageErrorDispatchMatcher();

        http
                // G-D014: SPA 이중 제출. 공개 경로(로그인·가입·OTP)의 상태 변경 요청도 보호한다(무시 경로 없음).
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                        // stateless 체인에서는 Access 쿠키로 인증된 요청마다 기본 CsrfAuthenticationStrategy가 실행돼
                        // XSRF-TOKEN 삭제 쿠키를 보냈다. CSRF 토큰 갱신은 로그인 최종 성공·로그아웃에서 CsrfTokenRenewer로만
                        // 한다(G-D014, GL-T018).
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                // MB-D012·G-D007: Access 쿠키 인증. Bean으로 만들지 않고 여기서 한 번만 등록한다(서블릿 필터 중복 방지).
                .addFilterBefore(new AccessTokenAuthenticationFilter(
                                accessTokenVerifier, loginSessionVerifier, handlerExceptionResolver, publicRequests),
                        AnonymousAuthenticationFilter.class)
                // G-D022: Bean으로 만들지 않고 여기서 한 번만 등록한다(서블릿 필터 중복 방지). 인가를 통과한 뒤에만 실행된다.
                .addFilterAfter(new ManageErrorPageFilter(manageErrorDispatches), AuthorizationFilter.class)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new ProblemDetailAuthenticationEntryPoint(handlerExceptionResolver))
                        .accessDeniedHandler(new ProblemDetailAccessDeniedHandler(handlerExceptionResolver)))
                .authorizeHttpRequests(authorize -> {
                    authorize.requestMatchers(jspViewForwards).permitAll();
                    authorize.requestMatchers(manageErrorDispatches).permitAll();
                    authorize.requestMatchers(publicRequests).permitAll();
                    authorize.requestMatchers(ADMIN_PATHS).hasRole(ADMIN_ROLE);
                    authorize.anyRequest().authenticated();
                });
        return http.build();
    }
}
