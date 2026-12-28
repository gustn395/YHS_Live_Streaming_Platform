package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.RecordingProperties;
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

/**
 * 녹화 Hook 전용 보안 체인(RC-D028). {@code POST} 한 경로만 맡고, 다른 메서드와 다른 내부 경로는 global 체인(인증 필요)으로 간다. 호출자가
 * 브라우저가 아니라 MediaMTX라서 CSRF·쿠키 인증·세션을 쓰지 않고, 비밀 검사 필터를 통과한 요청만 컨트롤러로 간다.
 */
@Configuration(proxyBeanMethods = false)
class RecordingHookSecurityConfig {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 130)
    SecurityFilterChain recordingHookFilterChain(HttpSecurity http, RecordingProperties properties) throws Exception {
        http
                .securityMatcher(PathPatternRequestMatcher.withDefaults()
                        .matcher(HttpMethod.POST, RecordingHookController.PATH))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // Bean이 아니라 new로 이 체인에만 한 번 등록한다(서블릿 필터 중복 등록 방지)
                .addFilterBefore(new RecordingHookSecretFilter(RecordingProperties.HOOK_USER, properties.hookSecret()),
                        AuthorizationFilter.class);
        return http.build();
    }
}
