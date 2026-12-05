package com.yhs.livestreaming.global.security.manage;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 관리 화면 경로에서 난 컨테이너 오류의 ERROR 디스패치(G-D022 (1)·(5)). 보안 체인의 인가 허용과 {@link ManageErrorPageFilter}가
 * 같은 인스턴스를 쓴다. 공통 조건은 디스패치 종류가 {@link DispatcherType#ERROR}이고(클라이언트가 직접 보낸 REQUEST는 해당 없음),
 * 컨테이너가 넣은 원래 요청 URI({@link RequestDispatcher#ERROR_REQUEST_URI})에서 context path를 경로 세그먼트 경계로 뗀 값이
 * {@code /manage}·{@code /manage/**}({@link ManagePaths}, {@code /management} 등은 해당 없음)인 것이다. 그 위에 둘 중 하나:
 * <ul>
 *     <li>최초 진입({@link #matchesEntry}): 실제 대상(context path를 뗀 요청 경로)이 {@code /error}</li>
 *     <li>처리 중 내부 렌더링: 유효한 처리 표지({@link ManageErrorPageFilter#isHandled})가 있고 실제 대상이 관리 오류 View
 *     ({@link ManageExceptionResolver#ERROR_VIEW}) 하나. 내장 Tomcat은 ERROR 디스패치 안의 forward도 ERROR로 보이게 하므로 이
 *     forward를 허용해야 오류 화면을 그릴 수 있다. 표지만으로 다른 대상은 허용하지 않는다.</li>
 * </ul>
 * 원래 URI 속성은 컨테이너가, 표지는 인가를 통과한 최초 진입을 처리하는 필터가 설정하는 요청 속성이라 클라이언트가 파라미터·헤더로
 * 넣을 수 없다. 공통 보안 구성은 이 매처만 알고 오류 View 경로는 모른다.
 */
public final class ManageErrorDispatchMatcher implements RequestMatcher {

    static final String ERROR_PATH = "/error";

    /** 인가 허용 범위: 최초 진입 또는 처리 중 오류 View 내부 렌더링. */
    @Override
    public boolean matches(HttpServletRequest request) {
        String target = managedErrorTarget(request);
        return ERROR_PATH.equals(target)
                || (ManageExceptionResolver.ERROR_VIEW.equals(target) && ManageErrorPageFilter.isHandled(request));
    }

    /** 오류 화면을 그려야 하는 최초 진입({@code /error}). 내부 렌더링은 해당하지 않는다. */
    boolean matchesEntry(HttpServletRequest request) {
        return ERROR_PATH.equals(managedErrorTarget(request));
    }

    /** 원래 URI가 관리 경로인 ERROR 디스패치의 실제 대상(context path를 뗀 경로). 아니면 {@code null}. */
    private static String managedErrorTarget(HttpServletRequest request) {
        if (request.getDispatcherType() != DispatcherType.ERROR
                || !(request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String originalUri)) {
            return null;
        }
        String contextPath = request.getContextPath();
        String original = withinApplication(originalUri, contextPath);
        if (original == null || !ManagePaths.matchesPath(original)) {
            return null;
        }
        return withinApplication(request.getRequestURI(), contextPath);
    }

    /** context path를 세그먼트 경계로 뗀 경로. context path 아래가 아니면 {@code null}이다({@code /app}에 {@code /appx/..}는 아님). */
    private static String withinApplication(String uri, String contextPath) {
        if (uri == null) {
            return null;
        }
        if (contextPath == null || contextPath.isEmpty()) {
            return uri;
        }
        if (uri.startsWith(contextPath + "/")) {
            return uri.substring(contextPath.length());
        }
        return null;
    }
}
