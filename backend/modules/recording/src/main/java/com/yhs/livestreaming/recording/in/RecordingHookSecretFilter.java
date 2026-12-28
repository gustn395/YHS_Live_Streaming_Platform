package com.yhs.livestreaming.recording.in;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 녹화 Hook의 비밀 검사(RC-D028). {@code Authorization: Basic} 값을 고정 사용자 이름과 녹화 전용 비밀로 상수 시간에 비교하고, 다르면 본문 없는
 * 401로 끝낸다. 헤더와 비밀은 로그에 남기지 않는다. Streaming 필터와 하는 일은 같지만 모듈 내부 구현을 서로 참조하지 않는다.
 */
final class RecordingHookSecretFilter extends OncePerRequestFilter {

    private static final String BASIC = "basic ";

    private final byte[] expected;

    RecordingHookSecretFilter(String user, String secret) {
        this.expected = (user + ":" + secret).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!matches(request.getHeader(HttpHeaders.AUTHORIZATION))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean matches(String header) {
        if (header == null || !header.regionMatches(true, 0, BASIC, 0, BASIC.length())) {
            return false;
        }
        try {
            // 사용자 이름에는 콜론이 없어 "이름:비밀" 전체를 한 번에 비교해도 뜻이 같다
            return MessageDigest.isEqual(Base64.getDecoder().decode(header.substring(BASIC.length()).trim()), expected);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
