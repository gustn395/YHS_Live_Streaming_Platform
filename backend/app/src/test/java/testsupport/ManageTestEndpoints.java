package testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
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

        /**
         * 실제 JSP 렌더링 예외(BC-T049). 운영 View {@code manage/home}이 결과 문구를 읽을 때 예외가 나서, Controller 단계 처리기를
         * 거치지 않고 컨테이너 ERROR 디스패치로 넘어간다.
         */
        @GetMapping("/manage/__test/render-failure")
        public String renderFailure(Model model) {
            model.addAttribute("result", new ExplodingResult());
            return "manage/home";
        }

        /** 컨테이너 {@code sendError} 경로(BC-T049): View 없이 상태만 정하고 오류 처리를 컨테이너에 맡긴다. */
        @GetMapping({"/manage/__test/send-error", "/management/__test/send-error"})
        public void sendError(HttpServletResponse response) throws IOException {
            response.sendError(HttpStatus.CONFLICT.value());
        }
    }

    /** JSP EL이 읽는 순간 예외를 던지는 결과 객체. 메시지는 응답에 나오면 안 된다. */
    public static class ExplodingResult {

        public String getCode() {
            throw new IllegalStateException("렌더링 내부 오류 테스트 – 응답에 나오면 안 된다");
        }

        public String getMessage() {
            return getCode();
        }
    }

    /** 관리 경로 오류 처리기가 REST 예외를 가로채지 않는지 확인하는 REST 엔드포인트. */
    @RestController
    public static class RestBoomTestController {

        @GetMapping("/test/protected/manage-rest-boom")
        public String boom() {
            throw new IllegalStateException("REST 내부 오류 테스트");
        }

        /** 관리 경로가 아닌 컨테이너 {@code sendError}. G-D022가 이 ERROR 디스패치를 바꾸지 않는지 본다. */
        @GetMapping("/test/protected/send-error")
        public void sendError(HttpServletResponse response) throws IOException {
            response.sendError(HttpStatus.CONFLICT.value());
        }
    }
}
