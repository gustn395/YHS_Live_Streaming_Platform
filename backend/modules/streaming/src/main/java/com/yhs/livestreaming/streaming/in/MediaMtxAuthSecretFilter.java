package com.yhs.livestreaming.streaming.in;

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
 * MediaMTX가 보내는 요청(외부 HTTP 인증·송출 신호)의 비밀 검사(ST-D019 (1)~(3)·ST-D028). {@code Authorization: Basic}의 사용자 이름과 비밀번호를 고정 사용자 이름·인증 요청
 * 비밀과 상수 시간으로 비교한다. 헤더가 없거나 형식이 틀리거나 다르면 401(본문 없음)로 끝내고 판정으로 넘기지 않는다(Fail-closed).
 * 헤더·비밀·요청 본문은 로그에 남기지 않는다. Bean이 아니라 전용 체인에서 {@code new}로 한 번만 등록한다(서블릿 필터 중복 등록 방지).
 */
final class MediaMtxAuthSecretFilter extends OncePerRequestFilter {

    private static final String BASIC = "basic ";

    private final byte[] expectedUser;
    private final byte[] expectedPassword;

    MediaMtxAuthSecretFilter(String expectedUser, String expectedPassword) {
        this.expectedUser = expectedUser.getBytes(StandardCharsets.UTF_8);
        this.expectedPassword = expectedPassword.getBytes(StandardCharsets.UTF_8);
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
        if (header == null || header.length() <= BASIC.length()
                || !header.regionMatches(true, 0, BASIC, 0, BASIC.length())) {
            return false;
        }
        String decoded;
        try {
            decoded = new String(Base64.getDecoder().decode(header.substring(BASIC.length()).trim()),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        int colon = decoded.indexOf(':');
        if (colon < 0) {
            return false;
        }
        boolean user = MessageDigest.isEqual(decoded.substring(0, colon).getBytes(StandardCharsets.UTF_8), expectedUser);
        boolean password = MessageDigest.isEqual(decoded.substring(colon + 1).getBytes(StandardCharsets.UTF_8),
                expectedPassword);
        return user & password;
    }
}
