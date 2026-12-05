package com.yhs.livestreaming.global.security.manage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * BC-T049·G-D022 (2)·(4): 관리 경로 ERROR 디스패치를 관리 오류 화면으로 바꾸는 필터. 원래 상태 유지(없으면 500),
 * 응답 commit 뒤에는 바꾸지 않음, 오류 화면 forward 실패 때 재귀·내부 정보·200 없음.
 */
class ManageErrorPageFilterTest {

    private final ManageErrorPageFilter filter = new ManageErrorPageFilter(new ManageErrorDispatchMatcher());

    @Test
    void manageErrorDispatchKeepsOriginalStatusAndForwardsToErrorPage() throws Exception {
        MockHttpServletRequest request = manageErrorDispatch(409);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getForwardedUrl()).isEqualTo(ManageExceptionResolver.ERROR_VIEW);
        assertThat(request.getAttribute(ManageExceptionResolver.ERROR_STATUS_ATTRIBUTE)).isEqualTo(409);
        assertThat(chain.getRequest()).as("BasicErrorController 등 다음 처리로 넘기지 않는다").isNull();
    }

    @Test
    void missingOrNonErrorStatusBecomesInternalServerError() throws Exception {
        for (Integer status : new Integer[] {null, 200, 302, 999}) {
            MockHttpServletRequest request = manageErrorDispatch(status);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, new MockFilterChain());

            assertThat(response.getStatus()).as("원래 상태 %s", status).isEqualTo(500);
            assertThat(request.getAttribute(ManageExceptionResolver.ERROR_STATUS_ATTRIBUTE)).isEqualTo(500);
        }
    }

    @Test
    void otherRequestsPassThroughUntouched() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/manage");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
        assertThat(response.getForwardedUrl()).isNull();
    }

    @Test
    void committedResponseIsLeftAsIs() throws Exception {
        MockHttpServletRequest request = manageErrorDispatch(500);
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(200);
        response.getWriter().write("partial");
        response.flushBuffer();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEqualTo("partial");
        assertThat(response.getForwardedUrl()).isNull();
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void failingErrorPageIsNotRethrownNorRetriedAndKeepsErrorStatus() throws Exception {
        AtomicInteger forwards = new AtomicInteger();
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error") {
            @Override
            public RequestDispatcher getRequestDispatcher(String path) {
                return new RequestDispatcher() {
                    @Override
                    public void forward(ServletRequest req, ServletResponse res) throws ServletException, IOException {
                        forwards.incrementAndGet();
                        // 오류 화면 처리 중 같은 요청이 다시 들어와도(재진입) 다시 그리지 않는다
                        filter.doFilter(req, res, new MockFilterChain());
                        res.getWriter();
                        throw new ServletException("내부 비밀 – 응답에 나오면 안 된다");
                    }

                    @Override
                    public void include(ServletRequest req, ServletResponse res) {
                        throw new UnsupportedOperationException();
                    }
                };
            }
        };
        prepareManageErrorDispatch(request, 500);

        assertThatCode(() -> filter.doFilter(request, response, new MockFilterChain())).doesNotThrowAnyException();

        assertThat(forwards.get()).isEqualTo(1);
        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getContentAsString()).doesNotContain("내부 비밀");
        assertThat(ManageErrorPageFilter.isHandled(request)).as("실패해도 표지는 처리 뒤 지운다").isFalse();
    }

    @Test
    void markerIsValidOnlyWhileRenderingTheErrorPage() throws Exception {
        AtomicReference<Boolean> handledDuringForward = new AtomicReference<>();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error") {
            @Override
            public RequestDispatcher getRequestDispatcher(String path) {
                return new RequestDispatcher() {
                    @Override
                    public void forward(ServletRequest req, ServletResponse res) {
                        handledDuringForward.set(ManageErrorPageFilter.isHandled(req));
                    }

                    @Override
                    public void include(ServletRequest req, ServletResponse res) {
                        throw new UnsupportedOperationException();
                    }
                };
            }
        };
        prepareManageErrorDispatch(request, 500);

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(handledDuringForward.get()).isTrue();
        assertThat(ManageErrorPageFilter.isHandled(request)).isFalse();
    }

    @Test
    void markerIsClearedWhenResponseWasAlreadyCommitted() throws Exception {
        MockHttpServletRequest request = manageErrorDispatch(500);
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.flushBuffer();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(ManageErrorPageFilter.isHandled(request)).isFalse();
    }

    @Test
    void internalRenderOfErrorViewPassesToChainWithoutRenderingAgain() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", ManageExceptionResolver.ERROR_VIEW);
        prepareManageErrorDispatch(request, 500);
        ManageErrorPageFilter.markHandled(request);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).as("JSP 렌더링으로 넘긴다").isSameAs(request);
        assertThat(response.getForwardedUrl()).isNull();
    }

    @Test
    void forgedMarkerAttributeIsNotTreatedAsHandled() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(ManageErrorPageFilter.HANDLED_ATTRIBUTE, Boolean.TRUE);

        assertThat(ManageErrorPageFilter.isHandled(request)).isFalse();
    }

    private static MockHttpServletRequest manageErrorDispatch(Integer status) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        prepareManageErrorDispatch(request, status);
        return request;
    }

    private static void prepareManageErrorDispatch(MockHttpServletRequest request, Integer status) {
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/manage/broadcasts");
        if (status != null) {
            request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        }
    }
}
