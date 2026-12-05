package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.global.security.manage.ManagePaths;
import com.yhs.livestreaming.global.security.manage.ManageResult;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.view.RedirectView;

/**
 * 관리 화면 방송 등록·내 방송 목록(BC-W06). 인증은 보안 체인이 맡고(G-D021) 소유자는 인증 주체에서만 정한다. 폼은 REST와 같은
 * {@link BroadcastCreateRequest}(BC-D024)로 바인딩·검증하고 같은 {@link BroadcastService}로 생성한다. 검증 실패는 같은 폼을
 * 400으로 다시 렌더링하고(BC-D038), 성공은 303 PRG다(BC-D039). 목록 페이지·표시는 BC-D041.
 */
@Controller
class ManageBroadcastViewController {

    /** 방송 관리 화면 기준 경로. 목록(GET)·등록(POST)은 이 경로, 등록 폼은 {@code /new}다. */
    static final String BASE_PATH = ManagePaths.HOME + "/broadcasts";
    static final int PAGE_SIZE = 20;
    private static final ZoneId DISPLAY_ZONE = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(DISPLAY_ZONE);

    private final BroadcastService broadcasts;

    ManageBroadcastViewController(BroadcastService broadcasts) {
        this.broadcasts = broadcasts;
    }

    @GetMapping(BASE_PATH)
    String list(@CurrentMember AuthenticatedMember me, @RequestParam(required = false) String page,
                @RequestParam(required = false) String result, Model model) {
        int current = normalizePage(page);
        Page<Broadcast> found = broadcasts.findMine(me.memberId(), current - 1, PAGE_SIZE);
        model.addAttribute("items", found.getContent().stream().map(ManageBroadcastItem::of).toList());
        model.addAttribute("page", current);
        model.addAttribute("hasPrevious", current > 1 && !found.isEmpty());
        model.addAttribute("hasNext", found.hasNext());
        model.addAttribute("beyondLastPage", found.isEmpty() && current > 1);
        ManageResult.fromCode(result).ifPresent(r -> model.addAttribute("result", r));
        return "manage/broadcasts/list";
    }

    @GetMapping(BASE_PATH + "/new")
    String newForm(Model model) {
        model.addAttribute("form", new BroadcastCreateRequest(null, null));
        return "manage/broadcasts/new";
    }

    @PostMapping(BASE_PATH)
    Object create(@CurrentMember AuthenticatedMember me, @Valid @ModelAttribute("form") BroadcastCreateRequest form,
                  BindingResult errors, HttpServletResponse response) {
        if (errors.hasErrors()) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            return "manage/broadcasts/new";
        }
        broadcasts.create(me.memberId(), form.title(), form.description());
        RedirectView view = new RedirectView(BASE_PATH + "?result=" + ManageResult.CREATED.code());
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return view;
    }

    /**
     * 화면 page(1부터)를 바로잡는다(BC-D041). 정수가 아니거나 1보다 작거나 0부터인 offset이 서비스 한도
     * ({@code page×size ≤ Integer.MAX_VALUE}, BC-D025)를 넘으면 첫 페이지다.
     */
    static int normalizePage(String raw) {
        int page;
        try {
            page = raw == null ? 1 : Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return 1;
        }
        if (page < 1 || (long) (page - 1) * PAGE_SIZE > Integer.MAX_VALUE) {
            return 1;
        }
        return page;
    }

    /**
     * 목록 한 줄의 화면 값. JSP는 이 값을 {@code c:out}으로 출력한다. JSP EL(RecordELResolver)이 반사로 접근자를 읽으므로
     * public이어야 한다.
     */
    public record ManageBroadcastItem(String title, String status, String statusLabel, String createdAt,
                               String createdAtText) {

        static ManageBroadcastItem of(Broadcast broadcast) {
            Instant createdAt = broadcast.getCreatedAt();
            return new ManageBroadcastItem(broadcast.getTitle(), broadcast.getStatus().name(),
                    label(broadcast.getStatus()), createdAt.toString(), DISPLAY_TIME.format(createdAt));
        }

        private static String label(BroadcastStatus status) {
            return switch (status) {
                case READY -> "방송 준비";
                case LIVE -> "방송 중";
                case INTERRUPTED -> "재연결 대기";
                case ENDED -> "방송 종료";
            };
        }
    }
}
