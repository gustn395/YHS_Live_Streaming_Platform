package com.yhs.livestreaming.chat.in;

import com.yhs.livestreaming.chat.app.ChatDeleteService;
import com.yhs.livestreaming.chat.app.ChatHistoryService;
import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.chat.in.dto.ChatConnectionCountResponse;
import com.yhs.livestreaming.chat.in.dto.ChatHistoryResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ProblemResponses;
import java.time.Instant;
import org.springframework.beans.propertyeditors.CustomNumberEditor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 채팅 기록 조회(CH-W03)·메시지 삭제(CH-W08)·접속자 수(CH-W10) REST. 공개 경로는 {@link ChatPublicEndpoints}가 정하고, 삭제는 global 보안 체인이
 * 인증·CSRF를 먼저 검사한다(G-D004, G-D014). 지우는 회원은 인증 주체에서만 꺼낸다.
 */
@RestController
@RequestMapping("/api/v1/broadcasts/{broadcastId:\\d+}/chats")
public class ApiV1ChatController implements ApiV1ChatSpec {

    private final ChatHistoryService history;
    private final ChatDeleteService deletion;
    private final ChatPresenceService presence;

    ApiV1ChatController(ChatHistoryService history, ChatDeleteService deletion, ChatPresenceService presence) {
        this.history = history;
        this.deletion = deletion;
        this.presence = presence;
    }

    /**
     * {@code before}·{@code after}·{@code size}의 빈 값·공백 값을 생략과 구분해 400으로 보낸다. 생략은 그대로 null이다. 이유와 근거는 module.md 2장
     * "기록 조회" 절.
     */
    @InitBinder({"before", "after", "size"})
    void rejectEmptyNumbers(WebDataBinder binder) {
        binder.registerCustomEditor(Long.class, new CustomNumberEditor(Long.class, false));
        binder.registerCustomEditor(Integer.class, new CustomNumberEditor(Integer.class, false));
    }

    /** {@code from}에만 전용 변환을 쓴다. 전역 {@code Instant} 변환은 그대로다(CH-D081 (4)). */
    @InitBinder("from")
    void parseUtcInstant(WebDataBinder binder) {
        binder.registerCustomEditor(Instant.class, new UtcInstantEditor());
    }

    @Override
    @GetMapping
    public ResponseEntity<ChatHistoryResponse> getHistory(@PathVariable long broadcastId,
                                                          @RequestParam(required = false) Long before,
                                                          @RequestParam(required = false) Long after,
                                                          @RequestParam(required = false) Instant from,
                                                          @RequestParam(required = false) Integer size) {
        if (from != null) {
            if (before != null || after != null) {
                throw new BusinessException(CommonErrorCode.INVALID_INPUT, "from은 before·after와 함께 쓸 수 없습니다.");
            }
            return ResponseEntity.ok(ChatHistoryResponse.from(history.findHistoryFrom(broadcastId, from, size)));
        }
        if (after != null) {
            if (before != null) { // 두 방향을 함께 쓰는 조회는 없다(CH-D040). 방송 조회보다 먼저 거절한다
                throw new BusinessException(CommonErrorCode.INVALID_INPUT, "before와 after는 함께 쓸 수 없습니다.");
            }
            return ResponseEntity.ok(ChatHistoryResponse.from(history.findHistoryAfter(broadcastId, after, size)));
        }
        return ResponseEntity.ok(ChatHistoryResponse.from(history.findHistory(broadcastId, before, size)));
    }

    @Override
    @GetMapping("/connections")
    public ResponseEntity<ChatConnectionCountResponse> getConnectionCount(@PathVariable long broadcastId) {
        return ResponseEntity.ok(ChatConnectionCountResponse.from(presence.count(broadcastId)));
    }

    @Override
    @DeleteMapping("/{messageId:\\d+}")
    public ResponseEntity<Void> delete(@PathVariable long broadcastId, @PathVariable long messageId,
                                       @CurrentMember AuthenticatedMember me) {
        deletion.delete(broadcastId, messageId, me.memberId());
        return ResponseEntity.noContent().build();
    }

    /**
     * 숫자가 아니거나 범위를 넘는 경로·쿼리 값(예: {@code before=abc})과 형식이 틀린 시각은 범위 밖 값과 같은 400 {@code COMMON_INVALID_INPUT}이다(CH-D012
     * (2)). 전역 처리는 이 경우를 {@code COMMON_BAD_REQUEST}로 내므로 이 컨트롤러에서만 바꾼다(④ 설계 세부 Q1). 본문은 공통 형식(ProblemDetail
     * + code, G-D003)이고 global 공개 팩토리 {@code ProblemResponses}로 만든다(RF-02 F04). detail에는 어느
     * 값이 틀렸는지(파라미터 이름)만 담고 입력 값은 되돌려 쓰지 않는다.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        String expected = Instant.class.equals(ex.getRequiredType())
                ? " 값은 2026-12-27T08:10:00Z 형식의 UTC 시각이어야 합니다." : " 값은 범위 안의 정수여야 합니다.";
        return ProblemResponses.of(CommonErrorCode.INVALID_INPUT, ex.getName() + expected);
    }
}
