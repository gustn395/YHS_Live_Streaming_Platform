package com.yhs.livestreaming.global.security.manage;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 관리 화면 경로의 컨테이너 오류(View 렌더링 예외·{@code sendError})를 관리 HTML 오류 화면으로 응답한다(G-D022 (2), BC-D036).
 * View 렌더링 예외는 Controller 단계 처리기({@link ManageExceptionResolver})를 거치지 않고 컨테이너 ERROR 디스패치({@code /error})로
 * 넘어오므로 여기서 받는다.
 * <ul>
 *     <li>{@link ManageErrorDispatchMatcher}에 맞는 요청만 처리하고 나머지는 그대로 넘긴다(관리 밖 ERROR 디스패치·REST 계약 불변).
 *     처리한 요청은 다음 처리({@code BasicErrorController})로 넘기지 않는다.</li>
 *     <li>상태 코드는 컨테이너가 넣은 원래 상태({@link RequestDispatcher#ERROR_STATUS_CODE})이고 4xx·5xx가 아니면 500이다.</li>
 *     <li>응답이 이미 전송(commit)됐으면 상태·본문을 바꿀 수 없으므로 로그만 남긴다(G-D022 (4)).</li>
 *     <li>처리하는 동안만 처리 표지를 붙여 오류 View 내부 렌더링을 인가받게 하고(G-D022 (5), {@link ManageErrorDispatchMatcher}),
 *     처리 중 재진입은 다시 그리지 않으며, 오류 화면 forward가 실패해도 다시 던지지 않는다(재귀 방지).</li>
 * </ul>
 * Bean으로 만들지 않고 {@code GlobalSecurityConfig}가 보안 체인 안(인가 필터 뒤)에 한 번만 넣는다. 서블릿 필터로 따로 등록되면
 * 같은 요청에 두 번 걸리거나 인가 전에 실행될 수 있다.
 */
public final class ManageErrorPageFilter implements Filter {

    static final String HANDLED_ATTRIBUTE = ManageErrorPageFilter.class.getName() + ".HANDLED";
    private static final Object HANDLED_MARKER = new Object();

    private static final Logger log = LoggerFactory.getLogger(ManageErrorPageFilter.class);

    private final ManageErrorDispatchMatcher matcher;

    public ManageErrorPageFilter(ManageErrorDispatchMatcher matcher) {
        this.matcher = matcher;
    }

    /** 처리 표지(G-D022 (5)). 이 비공개 객체와 같은 값만 유효하므로 이름이 같은 다른 속성은 표지가 아니다. */
    static void markHandled(ServletRequest request) {
        request.setAttribute(HANDLED_ATTRIBUTE, HANDLED_MARKER);
    }

    static boolean isHandled(ServletRequest request) {
        return request.getAttribute(HANDLED_ATTRIBUTE) == HANDLED_MARKER;
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;
        if (!matcher.matchesEntry(request)) {
            // 관리 밖 요청과, 처리 중 오류 View 내부 렌더링(G-D022 (5))은 그대로 넘긴다
            chain.doFilter(request, response);
            return;
        }
        if (isHandled(request)) {
            log.warn("관리 화면 오류 화면을 이미 처리하는 중이라 다시 그리지 않는다: {}", originalUri(request));
            return;
        }
        // 인가 필터 뒤에서만 실행되므로 표지는 인가를 통과한 최초 진입에만 붙고, 이 처리 동안에만 유효하다
        markHandled(request);
        try {
            if (response.isCommitted()) {
                log.warn("응답이 이미 전송돼 관리 화면 오류를 처리하지 못했다: {}", originalUri(request));
                return;
            }
            ManageExceptionResolver.render(request, response, statusOf(request));
        } finally {
            request.removeAttribute(HANDLED_ATTRIBUTE);
        }
    }

    private static int statusOf(HttpServletRequest request) {
        if (request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer status
                && status >= 400 && status <= 599) {
            return status;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR.value();
    }

    private static Object originalUri(HttpServletRequest request) {
        return request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
    }
}
