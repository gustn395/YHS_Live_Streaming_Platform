package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.broadcast.app.BroadcastErrorCode;
import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastResponse;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastUpdateRequest;
import com.yhs.livestreaming.broadcast.in.dto.MyBroadcastPageResponse;
import com.yhs.livestreaming.broadcast.in.dto.PublicBroadcastPageResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 방송 생성·조회·수정·삭제(BC-W02·W03)와 공개 목록(BC-W04) REST. 공개 경로는 숫자 ID 상세와 GET 공개 목록뿐이고({@link BroadcastPublicEndpoints}), 나머지는
 * global 보안 체인이 인증·CSRF를 먼저 검사한다(G-D004, G-D014). 소유자는 인증 주체에서만 꺼낸다.
 */
@RestController
@RequestMapping("/api/v1/broadcasts")
public class ApiV1BroadcastController implements ApiV1BroadcastSpec {

    private final BroadcastService broadcasts;

    ApiV1BroadcastController(BroadcastService broadcasts) {
        this.broadcasts = broadcasts;
    }

    @Override
    @PatchMapping("/{id:\\d+}")
    public ResponseEntity<Void> update(@PathVariable long id, @CurrentMember AuthenticatedMember me,
                                       @Valid @RequestBody BroadcastUpdateRequest request) {
        broadcasts.update(id, me.memberId(), request.title(), request.description());
        return ResponseEntity.noContent().build();
    }

    @Override
    @DeleteMapping("/{id:\\d+}")
    public ResponseEntity<Void> delete(@PathVariable long id, @CurrentMember AuthenticatedMember me) {
        broadcasts.delete(id, me.memberId());
        return ResponseEntity.noContent().build();
    }

    /** 서비스 프록시의 트랜잭션 커밋 중 발생한 낙관적 잠금 실패까지 HTTP 409로 변환한다(BC-D030). */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleChangeConflict(OptimisticLockingFailureException ex) {
        BroadcastErrorCode error = BroadcastErrorCode.BROADCAST_CHANGE_CONFLICT;
        ProblemDetail body = ProblemDetail.forStatusAndDetail(error.status(), error.detail());
        body.setProperty("code", error.code());
        return ResponseEntity.status(error.status()).body(body);
    }

    @Override
    @PostMapping
    public ResponseEntity<BroadcastResponse> create(@CurrentMember AuthenticatedMember me,
                                                    @Valid @RequestBody BroadcastCreateRequest request) {
        BroadcastResponse body = BroadcastResponse.from(
                broadcasts.create(me.memberId(), request.title(), request.description()));
        return ResponseEntity.created(URI.create("/api/v1/broadcasts/" + body.id())).body(body);
    }

    @Override
    @GetMapping("/{id:\\d+}")
    public ResponseEntity<BroadcastResponse> getDetail(@PathVariable long id) {
        return ResponseEntity.ok(BroadcastResponse.from(broadcasts.getDetail(id)));
    }

    @Override
    @GetMapping
    public ResponseEntity<PublicBroadcastPageResponse> getPublicList(@RequestParam(required = false) String keyword,
                                                                     @RequestParam(required = false) Integer page,
                                                                     @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(PublicBroadcastPageResponse.from(broadcasts.findPublic(keyword, page, size)));
    }

    @Override
    @GetMapping("/me")
    public ResponseEntity<MyBroadcastPageResponse> getMine(@CurrentMember AuthenticatedMember me,
                                                           @RequestParam(required = false) Integer page,
                                                           @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(MyBroadcastPageResponse.from(broadcasts.findMine(me.memberId(), page, size)));
    }
}
