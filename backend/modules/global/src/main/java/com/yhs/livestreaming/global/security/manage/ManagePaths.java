package com.yhs.livestreaming.global.security.manage;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 관리 화면(JSP) 경로 {@code /manage}·{@code /manage/**}(G-D021). 경로 세그먼트 경계로 판정하므로 {@code /management}·
 * {@code /manage-other}는 해당하지 않는다.
 */
public final class ManagePaths {

    /** 관리 화면 첫 화면이자 만료된 비GET 요청의 로그인 뒤 도착지(G-D021). */
    public static final String HOME = "/manage";

    private static final RequestMatcher REQUESTS = PathPatternRequestMatcher.withDefaults().matcher(HOME + "/**");

    private ManagePaths() {
    }

    public static boolean matches(HttpServletRequest request) {
        return REQUESTS.matches(request);
    }
}
