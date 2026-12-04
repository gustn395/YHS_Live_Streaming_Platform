package testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.view.RedirectView;

/**
 * 관리 화면(JSP) 검증 전용 엔드포인트(BC-D037). 테스트 소스에만 있어 운영 WAR에 들어가지 않고, 컴포넌트 스캔 패키지
 * 밖(testsupport)이라 {@code @Import(ManageTestEndpoints.class)}로 가져온 테스트에서만 등록된다. 보안은 실제 운영
 * SecurityFilterChain을 그대로 쓴다(공개 경로를 따로 등록하지 않는다).
 */
@TestConfiguration(proxyBeanMethods = false)
public class ManageTestEndpoints {

    /** PRG 결과 코드(BC-D035). 운영 허용 목록에 있는 값. */
    public static final String SAVED_RESULT = "saved";

    @Controller
    public static class ManageFormTestController {

        /** 폼 제출 → 303 PRG. View 없이 리다이렉트만 한다. */
        @PostMapping("/manage/__test/form")
        public RedirectView submit() {
            RedirectView view = new RedirectView("/manage?result=" + SAVED_RESULT);
            view.setStatusCode(HttpStatus.SEE_OTHER);
            return view;
        }

        @GetMapping("/manage/__test/boom")
        public String boom() {
            throw new IllegalStateException("관리 화면 내부 오류 테스트 – 응답에 나오면 안 된다");
        }

        @GetMapping("/manage/__test/denied")
        public String denied() {
            throw new AccessDeniedException("관리 화면 권한 없음 테스트");
        }
    }

    /** 관리 경로 오류 처리기가 REST 예외를 가로채지 않는지 확인하는 REST 엔드포인트. */
    @RestController
    public static class RestBoomTestController {

        @GetMapping("/test/protected/manage-rest-boom")
        public String boom() {
            throw new IllegalStateException("REST 내부 오류 테스트");
        }
    }
}
