package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.broadcast.app.BroadcastErrorCode;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.app.ExpectedMemberCheck;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastUpdateRequest;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.security.manage.ManagePaths;
import com.yhs.livestreaming.global.security.manage.ManageResult;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/**
 * 관리 화면 방송 등록·내 방송 목록(BC-W06)·수정·삭제(BC-W07). 인증은 보안 체인이 맡고(G-D021) 소유자는 인증 주체에서만 정한다.
 * 폼은 REST와 같은 요청 DTO(BC-D024)로 바인딩·검증하고 같은 {@link BroadcastService}로 처리한다. 검증 실패는 같은 폼을 400으로
 * 다시 렌더링하고(BC-D038·BC-D042), 성공은 303 PRG다(BC-D039·BC-D042·BC-D043). 목록 페이지·표시는 BC-D041. 거부(403·404·409)는
 * 예외로 던져 관리 화면 오류 처리기가 HTML 오류 화면으로 응답한다(BC-D036·BC-D044).
 */
@Controller
class ManageBroadcastViewController {

    /** 방송 관리 화면 기준 경로. 목록(GET)·등록(POST)은 이 경로, 등록 폼은 {@code /new}다. */
    static final String BASE_PATH = ManagePaths.HOME + "/broadcasts";
    static final int PAGE_SIZE = 20;
    private static final String EDIT_VIEW = "manage/broadcasts/edit";
    private static final String ERROR_VIEW = "error/manage-error";
    private static final String ERROR_STATUS_ATTRIBUTE = "errorStatus";
    private static final String ERROR_REASON_ATTRIBUTE = "errorReason";
    private static final String EXPECTED_MEMBER_MISMATCH_REASON = "expected-member-mismatch";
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

    /** 등록 폼. 화면을 그리는 회원의 memberId를 숨은 필드로 넣는다(BC-D077 (2)). */
    @GetMapping(BASE_PATH + "/new")
    String newForm(@CurrentMember AuthenticatedMember me, Model model) {
        model.addAttribute("form", new BroadcastCreateRequest(null, null, me.memberId()));
        return "manage/broadcasts/new";
    }

    /**
     * 등록(BC-D038·BC-D077 (2)). 판정 순서: 숨은 예상 memberId 형식(없거나 틀리면 400 공통 오류 화면, 입력을 다시 그리지 않음) →
     * 회원 일치(서비스와 같은 판정, 다르면 409 오류 화면에 전용 문구) → 제목·설명 검증(400 재렌더링, 입력 유지) → 생성.
     */
    @PostMapping(BASE_PATH)
    Object create(@CurrentMember AuthenticatedMember me, @Valid @ModelAttribute("form") BroadcastCreateRequest form,
                  BindingResult errors, HttpServletResponse response) {
        if (form.expectedMemberId() == null || errors.hasFieldErrors("expectedMemberId")) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "요청 값이 올바르지 않습니다.");
        }
        try {
            ExpectedMemberCheck.require(me.memberId(), form.expectedMemberId());
            if (errors.hasErrors()) {
                response.setStatus(HttpStatus.BAD_REQUEST.value());
                return "manage/broadcasts/new";
            }
            broadcasts.create(me.memberId(), form.expectedMemberId(), form.title(), form.description());
        } catch (BusinessException ex) {
            if (!ExpectedMemberCheck.isMismatch(ex)) {
                throw ex;
            }
            return expectedMemberMismatchPage();
        }
        return seeOther(ManageResult.CREATED);
    }

    /**
     * 예상 memberId 불일치 화면: 관리 화면 공통 오류 JSP를 409로 그리고, 사유 속성으로 BC-D044와 다른 고정 문구를 고르게 한다.
     * 다른 오류의 처리 흐름(관리 화면 오류 처리기)은 그대로다.
     */
    private static ModelAndView expectedMemberMismatchPage() {
        ModelAndView page = new ModelAndView(ERROR_VIEW);
        page.setStatus(HttpStatus.CONFLICT);
        page.addObject(ERROR_STATUS_ATTRIBUTE, HttpStatus.CONFLICT.value());
        page.addObject(ERROR_REASON_ATTRIBUTE, EXPECTED_MEMBER_MISMATCH_REASON);
        return page;
    }

    /** 수정 화면. 존재·소유권을 판정한 뒤 현재 값을 보인다(BC-D042 (1)). */
    @GetMapping(BASE_PATH + "/{id}/edit")
    String editForm(@CurrentMember AuthenticatedMember me, @PathVariable("id") String rawId, Model model) {
        Broadcast broadcast = broadcasts.getOwned(parseId(rawId), me.memberId());
        model.addAttribute("form", new BroadcastUpdateRequest(broadcast.getTitle(), broadcast.getDescription()));
        model.addAttribute("broadcast", ManageBroadcastEdit.of(broadcast));
        return EDIT_VIEW;
    }

    /**
     * 수정(BC-D042). 업무 입력은 title·description만 바인딩한다. 검증 실패 때도 다시 렌더링하기 전에 존재·소유권을 먼저 판정해
     * 타인 방송의 정보를 보이지 않는다(REST PATCH와 다른 점, BC-D042 (3)).
     */
    @PostMapping(BASE_PATH + "/{id}/edit")
    Object update(@CurrentMember AuthenticatedMember me, @PathVariable("id") String rawId,
                  @Valid @ModelAttribute("form") BroadcastUpdateRequest form, BindingResult errors,
                  Model model, HttpServletResponse response) {
        long id = parseId(rawId);
        if (errors.hasErrors()) {
            model.addAttribute("broadcast", ManageBroadcastEdit.of(broadcasts.getOwned(id, me.memberId())));
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            return EDIT_VIEW;
        }
        try {
            broadcasts.update(id, me.memberId(), form.title(), form.description());
        } catch (OptimisticLockingFailureException e) {
            throw changeConflict();
        }
        return seeOther(ManageResult.UPDATED);
    }

    /** 논리 삭제(BC-D043). READY·ENDED만 삭제되고 LIVE·INTERRUPTED는 서비스가 409로 거부한다(직접 POST 포함). */
    @PostMapping(BASE_PATH + "/{id}/delete")
    RedirectView delete(@CurrentMember AuthenticatedMember me, @PathVariable("id") String rawId) {
        long id = parseId(rawId);
        try {
            broadcasts.delete(id, me.memberId());
        } catch (OptimisticLockingFailureException e) {
            throw changeConflict();
        }
        return seeOther(ManageResult.DELETED);
    }

    /**
     * 경로의 방송 ID. 숫자가 아니거나(소수 포함) 0 이하이거나 long 범위를 넘으면 없는 방송과 같은 404다(BC-D042 (6)). 형 변환 실패를
     * 전역 처리기에 맡기면 500으로 분류되므로 여기서 판단한다.
     */
    static long parseId(String raw) {
        long id;
        try {
            id = Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw notFound();
        }
        if (id < 1) {
            throw notFound();
        }
        return id;
    }

    private static BusinessException notFound() {
        return new BusinessException(BroadcastErrorCode.BROADCAST_NOT_FOUND,
                BroadcastErrorCode.BROADCAST_NOT_FOUND.detail());
    }

    /** 낙관적 잠금 충돌(BC-D030). 관리 화면 오류 처리기는 이 예외 종류를 모르므로 409 업무 예외로 바꾼다(BC-D044). */
    private static BusinessException changeConflict() {
        return new BusinessException(BroadcastErrorCode.BROADCAST_CHANGE_CONFLICT,
                BroadcastErrorCode.BROADCAST_CHANGE_CONFLICT.detail());
    }

    private static RedirectView seeOther(ManageResult result) {
        RedirectView view = new RedirectView(BASE_PATH + "?result=" + result.code());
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
    public record ManageBroadcastItem(long id, String title, String status, String statusLabel, String createdAt,
                               String createdAtText) {

        static ManageBroadcastItem of(Broadcast broadcast) {
            Instant createdAt = broadcast.getCreatedAt();
            return new ManageBroadcastItem(broadcast.getId(), broadcast.getTitle(), broadcast.getStatus().name(),
                    label(broadcast.getStatus()), createdAt.toString(), DISPLAY_TIME.format(createdAt));
        }
    }

    /**
     * 수정 화면의 읽기 전용 값(BC-D042 (1)·BC-D043 (2)). 삭제 가능 여부는 화면 안내용이고 판정은 서비스가 한다. JSP EL이 반사로 읽으므로
     * public이다.
     */
    public record ManageBroadcastEdit(long id, String status, String statusLabel, boolean deletable) {

        static ManageBroadcastEdit of(Broadcast broadcast) {
            BroadcastStatus status = broadcast.getStatus();
            return new ManageBroadcastEdit(broadcast.getId(), status.name(), label(status),
                    broadcast.isDeletableStatus());
        }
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
