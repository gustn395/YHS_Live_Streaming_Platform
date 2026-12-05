package com.yhs.livestreaming.global.security.manage;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.ErrorResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * 관리 화면(JSP) 경로의 오류를 HTML로 처리한다(G-D021, BC-D036). 관리 경로가 아니면 {@code null}을 돌려 기존
 * ProblemDetail 처리({@code GlobalExceptionHandler})로 넘긴다.
 * <p>보안 필터 단계(401 처리기·403 처리기·세션 저장소 장애)도 MVC 예외 처리기({@code handlerExceptionResolver})를 거치므로
 * 이 처리기가 같은 경로로 받는다. 필터 단계에서는 돌려준 {@link ModelAndView}를 렌더링할 주체가 없어서, 상태 코드를 정한 뒤
 * 오류 JSP로 직접 forward하고 빈 {@link ModelAndView}(처리 완료, 더 렌더링하지 않음)를 돌려준다.
 * <ul>
 *     <li>미인증: GET·HEAD는 302 {@code /login?from=<원래 경로와 쿼리>}, 그 밖의 메서드는 303 {@code /login?from=/manage}.
 *     요청 본문은 다시 보내지 않는다(자동 재제출 없음).</li>
 *     <li>그 밖의 오류: 실제 상태 코드(403·404·500·503 등)를 유지한 채 공통 오류 화면. 내부 정보는 화면에 넣지 않는다.</li>
 * </ul>
 * forward는 서블릿 FORWARD 디스패치다. 내장 Tomcat은 forward에도 보안 필터의 인가를 다시 적용하므로 {@code GlobalSecurityConfig}가
 * FORWARD이면서 {@code /WEB-INF/views/**}인 요청만 허용한다. JSP는 {@code WEB-INF} 아래라 클라이언트가 직접 요청할 수 없다.
 */
public class ManageExceptionResolver implements HandlerExceptionResolver {

    /** 관리 화면 공통 오류 JSP. ERROR 디스패치 안의 내부 렌더링 허용은 {@link ManageErrorDispatchMatcher}가 판정한다(G-D022 (5)). */
    static final String ERROR_VIEW = "/WEB-INF/views/error/manage-error.jsp";
    static final String ERROR_STATUS_ATTRIBUTE = "errorStatus";
    private static final String LOGIN_PATH = "/login";

    private static final Logger log = LoggerFactory.getLogger(ManageExceptionResolver.class);

    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    @Override
    public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object handler,
                                         Exception ex) {
        if (!ManagePaths.matches(request)) {
            return null;
        }
        if (response.isCommitted()) {
            log.warn("응답이 이미 전송돼 관리 화면 오류를 처리하지 못했다: {} {}", request.getMethod(), request.getRequestURI());
            return new ModelAndView();
        }
        if (ex instanceof AuthenticationException || (ex instanceof AccessDeniedException && isAnonymous())) {
            redirectToLogin(request, response);
            return new ModelAndView();
        }
        int status = statusOf(ex);
        if (status >= 500 && status != HttpStatus.SERVICE_UNAVAILABLE.value()) {
            log.error("관리 화면 처리 중 오류: {} {}", request.getMethod(), request.getRequestURI(), ex);
        }
        render(request, response, status);
        return new ModelAndView();
    }

    /**
     * 인가 단계의 거부가 익명 사용자 때문인지. CSRF 필터는 인증 필터보다 앞이라 CSRF 거부 때는 인증 객체가 아직 없고({@code null}),
     * 그때는 익명으로 보지 않아 로그인 리다이렉트가 아니라 403 오류 화면이 된다(G-D021: CSRF 누락·변조는 인증 여부와 관계없이 403).
     * 근거 테스트: {@code ManageRenderingIntegrationTest#anonymousMissingCsrfRendersForbiddenPageOnceWithoutRedirect}.
     */
    private boolean isAnonymous() {
        return trustResolver.isAnonymous(SecurityContextHolder.getContext().getAuthentication());
    }

    private static int statusOf(Exception ex) {
        if (ex instanceof LoginSessionStoreUnavailableException) {
            return HttpStatus.SERVICE_UNAVAILABLE.value();
        }
        if (ex instanceof AccessDeniedException) {
            return HttpStatus.FORBIDDEN.value();
        }
        if (ex instanceof BusinessException business) {
            return business.errorCode().status().value();
        }
        if (ex instanceof ErrorResponse errorResponse) {
            return errorResponse.getStatusCode().value();
        }
        return HttpStatus.INTERNAL_SERVER_ERROR.value();
    }

    private static void redirectToLogin(HttpServletRequest request, HttpServletResponse response) {
        boolean safeMethod = HttpMethod.GET.matches(request.getMethod()) || HttpMethod.HEAD.matches(request.getMethod());
        String from = safeMethod ? originalPath(request) : ManagePaths.HOME;
        response.setStatus(safeMethod ? HttpStatus.FOUND.value() : HttpStatus.SEE_OTHER.value());
        response.setHeader("Location", LOGIN_PATH + "?from=" + URLEncoder.encode(from, StandardCharsets.UTF_8));
    }

    /** 서버가 만든 같은 출처 내부 경로(경로와 쿼리). 관리 경로 매처를 통과한 요청이라 {@code /manage}로 시작한다. */
    private static String originalPath(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String query = request.getQueryString();
        return query == null ? path : path + "?" + query;
    }

    /**
     * 상태 코드를 먼저 정한 뒤 공통 오류 화면으로 forward한다. Controller 단계 오류(이 처리기)와 컨테이너 ERROR 디스패치
     * ({@link ManageErrorPageFilter})가 함께 쓴다. forward가 실패해도 예외를 다시 던지지 않는다: 상태 코드는 이미 오류 값이라 200이
     * 되지 않고, 예외를 컨테이너로 넘기면 오류 처리가 다시 시작되거나 컨테이너 기본 오류 화면에 내부 정보가 나올 수 있다(G-D022 (2)).
     */
    static void render(HttpServletRequest request, HttpServletResponse response, int status) {
        response.resetBuffer();
        response.setStatus(status);
        request.setAttribute(ERROR_STATUS_ATTRIBUTE, status);
        try {
            request.getRequestDispatcher(ERROR_VIEW).forward(request, response);
        } catch (ServletException | IOException | RuntimeException e) {
            log.error("관리 화면 오류 화면을 렌더링하지 못했다: {} {}", request.getMethod(), request.getRequestURI(), e);
        }
    }
}
