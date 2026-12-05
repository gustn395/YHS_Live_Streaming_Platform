package com.yhs.livestreaming.global.security.manage;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.server.PathContainer;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * 관리 화면(JSP) 경로 {@code /manage}·{@code /manage/**}(G-D021). 경로 세그먼트 경계로 판정하므로 {@code /management}·
 * {@code /manage-other}는 해당하지 않는다.
 */
public final class ManagePaths {

    /** 관리 화면 첫 화면이자 만료된 비GET 요청의 로그인 뒤 도착지(G-D021). */
    public static final String HOME = "/manage";

    private static final String PATTERN = HOME + "/**";
    private static final RequestMatcher REQUESTS = PathPatternRequestMatcher.withDefaults().matcher(PATTERN);
    private static final PathPattern PATHS = PathPatternParser.defaultInstance.parse(PATTERN);

    private ManagePaths() {
    }

    public static boolean matches(HttpServletRequest request) {
        return REQUESTS.matches(request);
    }

    /** context path를 뗀 앱 내부 경로(예: ERROR 디스패치의 원래 URI)가 관리 경로인지. {@link #matches}와 같은 패턴이다(G-D022). */
    public static boolean matchesPath(String pathWithinApplication) {
        return PATHS.matches(PathContainer.parsePath(pathWithinApplication));
    }
}
