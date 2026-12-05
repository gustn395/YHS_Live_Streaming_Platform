package com.yhs.livestreaming.global.security.manage;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * BC-T049·G-D022 (1)·(5): ERROR 디스패치 허용 범위. 최초 진입은 실제 대상 {@code /error} + 컨테이너 원래 URI가
 * {@code /manage}·{@code /manage/**}일 때만, 내부 렌더링은 여기에 유효한 처리 표지 + 대상이 관리 오류 View 하나일 때만
 * 일치한다. context path는 세그먼트 경계로 떼어 낸다.
 */
class ManageErrorDispatchMatcherTest {

    private final ManageErrorDispatchMatcher matcher = new ManageErrorDispatchMatcher();

    @ParameterizedTest
    @ValueSource(strings = {"/manage", "/manage/", "/manage/broadcasts", "/manage/broadcasts/1/edit"})
    void errorDispatchFromManagePathMatches(String originalUri) {
        assertThat(matcher.matches(errorDispatch("", "/error", originalUri))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/management", "/manage-other", "/managex/a", "/api/v1/broadcasts", "/", "/error",
            "/WEB-INF/views/manage/home.jsp", "/x/manage"})
    void errorDispatchFromOtherPathDoesNotMatch(String originalUri) {
        assertThat(matcher.matches(errorDispatch("", "/error", originalUri))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/error/x", "/errors", "/manage", "/other-error"})
    void errorDispatchToOtherTargetDoesNotMatch(String target) {
        assertThat(matcher.matches(errorDispatch("", target, "/manage/broadcasts"))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"REQUEST", "FORWARD", "INCLUDE", "ASYNC"})
    void nonErrorDispatchToErrorDoesNotMatchEvenWithAttribute(DispatcherType type) {
        MockHttpServletRequest request = errorDispatch("", "/error", "/manage");
        request.setDispatcherType(type);

        assertThat(matcher.matches(request)).isFalse();
    }

    @Test
    void errorDispatchWithoutOriginalUriDoesNotMatch() {
        MockHttpServletRequest request = errorDispatch("", "/error", null);

        assertThat(matcher.matches(request)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "/app, /app/error, /app/manage, true",
            "/app, /app/error, /app/manage/broadcasts, true",
            "/app, /app/error, /appx/manage, false",
            "/app, /app/error, /app, false",
            "/app, /app/error, /manage, false",
            "/app, /app/error, /app/management, false",
            "/app, /error, /app/manage, false"
    })
    void contextPathIsRemovedOnSegmentBoundary(String contextPath, String requestUri, String originalUri,
                                               boolean expected) {
        assertThat(matcher.matches(errorDispatch(contextPath, requestUri, originalUri))).isEqualTo(expected);
    }

    // ---- G-D022 (5): 처리 중 관리 오류 View 내부 렌더링 ----

    @ParameterizedTest
    @CsvSource({"'', ''", "/app, /app"})
    void internalRenderOfErrorViewMatchesOnlyAsRenderNotEntry(String contextPath, String prefix) {
        MockHttpServletRequest request = errorDispatch(contextPath, prefix + ManageExceptionResolver.ERROR_VIEW,
                prefix + "/manage/broadcasts");
        ManageErrorPageFilter.markHandled(request);

        assertThat(matcher.matches(request)).isTrue();
        assertThat(matcher.matchesEntry(request)).as("필터가 다시 그리지 않도록 최초 진입이 아니다").isFalse();
    }

    @Test
    void internalRenderWithoutMarkerDoesNotMatch() {
        assertThat(matcher.matches(errorDispatch("", ManageExceptionResolver.ERROR_VIEW, "/manage"))).isFalse();
    }

    @Test
    void forgedMarkerWithSameNameButOtherValueDoesNotMatch() {
        MockHttpServletRequest request = errorDispatch("", ManageExceptionResolver.ERROR_VIEW, "/manage");
        request.setAttribute(ManageErrorPageFilter.HANDLED_ATTRIBUTE, Boolean.TRUE);

        assertThat(matcher.matches(request)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/WEB-INF/views/manage/home.jsp", "/WEB-INF/views/error/other.jsp",
            "/WEB-INF/views/error/manage-error.jspx", "/WEB-INF/views/error/manage-error.jsp/x",
            "/WEB-INF/views/error", "/manage/broadcasts", "/api/v1/broadcasts"})
    void markerDoesNotAllowOtherInternalTargets(String target) {
        MockHttpServletRequest request = errorDispatch("", target, "/manage/broadcasts");
        ManageErrorPageFilter.markHandled(request);

        assertThat(matcher.matches(request)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/management", "/api/v1/broadcasts", "/x/manage", "/"})
    void markerDoesNotAllowRenderForNonManageOriginalUri(String originalUri) {
        MockHttpServletRequest request = errorDispatch("", ManageExceptionResolver.ERROR_VIEW, originalUri);
        ManageErrorPageFilter.markHandled(request);

        assertThat(matcher.matches(request)).isFalse();
    }

    @Test
    void markerDoesNotAllowRenderWithoutOriginalUri() {
        MockHttpServletRequest request = errorDispatch("", ManageExceptionResolver.ERROR_VIEW, null);
        ManageErrorPageFilter.markHandled(request);

        assertThat(matcher.matches(request)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"REQUEST", "FORWARD", "INCLUDE", "ASYNC"})
    void markerDoesNotAllowRenderForNonErrorDispatch(DispatcherType type) {
        MockHttpServletRequest request = errorDispatch("", ManageExceptionResolver.ERROR_VIEW, "/manage");
        ManageErrorPageFilter.markHandled(request);
        request.setDispatcherType(type);

        assertThat(matcher.matches(request)).isFalse();
    }

    private static MockHttpServletRequest errorDispatch(String contextPath, String requestUri, String originalUri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", requestUri);
        request.setContextPath(contextPath);
        request.setDispatcherType(DispatcherType.ERROR);
        if (originalUri != null) {
            request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, originalUri);
        }
        return request;
    }
}
