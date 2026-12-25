package com.yhs.livestreaming.donation.in;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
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
import org.springframework.util.StringUtils;

/**
 * Toss Webhook 전용 보안 체인(DN-D054 (1)). global 체인보다 먼저 적용되고 Webhook {@code POST} 하나만 맡는다. 같은 경로의 다른 메서드와 다른
 * 후원 경로는 global 체인(쿠키 인증·CSRF)으로 간다. 호출자가 브라우저가 아니라 Toss라 로그인과 CSRF 토큰이 없고, 발신자를 확인할 방법도
 * 없다(DN-D058).
 *
 * <p>multipart 요청은 이 체인에서 400으로 끝낸다. {@code DispatcherServlet}이 Controller보다 먼저 본문을 해석해 64KB 상한이 적용되지 않고,
 * 해석 오류는 공통 예외 처리로 가기 때문이다(DN-D054 (5)·(6)).
 */
@Configuration(proxyBeanMethods = false)
class TossWebhookSecurityConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 120)
    SecurityFilterChain tossWebhookFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher(PathPatternRequestMatcher.withDefaults()
                        .matcher(HttpMethod.POST, TossWebhookController.PATH))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // Bean이 아니라 이 체인에만 등록한다(서블릿 필터 중복 등록 방지)
                .addFilterBefore(TossWebhookSecurityConfig::rejectMultipart, AuthorizationFilter.class);
        return http.build();
    }

    private static void rejectMultipart(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (StringUtils.startsWithIgnoreCase(request.getContentType(), "multipart/")) {
            ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        chain.doFilter(request, response);
    }
}
