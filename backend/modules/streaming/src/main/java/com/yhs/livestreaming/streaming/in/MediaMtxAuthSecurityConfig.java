package com.yhs.livestreaming.streaming.in;

import com.yhs.livestreaming.streaming.app.PublishProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

/**
 * MediaMTX 전용 보안 체인(ST-D019 (1)·ST-D028). global 체인보다 먼저 적용되고 외부 HTTP 인증·송출 신호의 {@code POST} 두 경로만 맡는다. 같은
 * 경로의 다른 메서드와 다른 내부 경로는 이 체인에 걸리지 않아 global 체인(인증 필요)으로 간다. global 보안 체인·공개 경로 확장점은
 * 바꾸지 않는다.
 * <ul>
 *     <li>CSRF·Access 쿠키 인증을 쓰지 않는다: 호출자는 브라우저가 아니라 MediaMTX이고, 인증 요청 비밀(Basic)로 확인한다.</li>
 *     <li>세션·RequestCache·SecurityContext 저장 없음. HTTP Basic·폼 로그인·로그아웃 필터를 쓰지 않는다(사용자 저장소를 만들지 않는다).</li>
 *     <li>비밀 검사 필터를 통과한 요청만 판정으로 간다. 그 뒤 인가는 {@code permitAll}이다.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class MediaMtxAuthSecurityConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 110)
    SecurityFilterChain mediaMtxAuthFilterChain(HttpSecurity http, PublishProperties properties) throws Exception {
        http
                .securityMatcher(new OrRequestMatcher(
                        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, MediaMtxAuthController.PATH),
                        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, MediaMtxSignalController.PATH)))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // Bean이 아니라 new로 이 체인에만 한 번 등록한다(서블릿 필터 중복 등록 방지)
                .addFilterBefore(new MediaMtxAuthSecretFilter(PublishProperties.MEDIAMTX_AUTH_USER,
                        properties.authSecret()), AuthorizationFilter.class);
        return http.build();
    }
}
