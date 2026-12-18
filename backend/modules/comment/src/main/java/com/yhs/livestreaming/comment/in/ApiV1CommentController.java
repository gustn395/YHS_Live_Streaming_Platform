package com.yhs.livestreaming.comment.in;

import com.yhs.livestreaming.comment.app.CommentChangeService;
import com.yhs.livestreaming.comment.app.CommentCreateService;
import com.yhs.livestreaming.comment.app.CommentErrorCode;
import com.yhs.livestreaming.comment.app.CommentListService;
import com.yhs.livestreaming.comment.domain.InvalidCommentContentException;
import com.yhs.livestreaming.comment.in.dto.CommentCreateRequest;
import com.yhs.livestreaming.comment.in.dto.CommentPageResponse;
import com.yhs.livestreaming.comment.in.dto.CommentResponse;
import com.yhs.livestreaming.comment.in.dto.CommentUpdateRequest;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import jakarta.validation.Valid;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 댓글 REST(CM-W03 작성, CM-W04 공개 목록, CM-W05 수정·삭제). global 보안 체인이 인증·CSRF를 먼저 검사하고(G-D004, G-D014), 작성자는 인증 주체에서만
 * 꺼낸다. 목록은 비로그인으로 부를 수 있다({@link CommentPublicEndpoints}).
 */
@RestController
@RequestMapping("/api/v1/broadcasts/{broadcastId:\\d+}/comments")
public class ApiV1CommentController implements ApiV1CommentSpec {

    private final CommentCreateService creation;
    private final CommentListService listing;
    private final CommentChangeService changes;

    ApiV1CommentController(CommentCreateService creation, CommentListService listing, CommentChangeService changes) {
        this.creation = creation;
        this.listing = listing;
        this.changes = changes;
    }

    /** 댓글 단건 조회 API가 없어 {@code Location}을 넣지 않는다(CM-D012). */
    @Override
    @PostMapping
    public ResponseEntity<CommentResponse> create(@PathVariable long broadcastId, @CurrentMember AuthenticatedMember me,
                                                  @Valid @RequestBody CommentCreateRequest request) {
        CommentResponse body = CommentResponse.from(
                creation.create(broadcastId, me.memberId(), request.expectedMemberId(), request.content()));
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    @Override
    @GetMapping
    public CommentPageResponse list(@PathVariable long broadcastId, @RequestParam(required = false) Integer page,
                                    @RequestParam(required = false) Integer size) {
        return CommentPageResponse.from(listing.list(broadcastId, page, size));
    }

    @Override
    @PatchMapping("/{commentId:\\d+}")
    public CommentResponse edit(@PathVariable long broadcastId, @PathVariable long commentId,
                                @CurrentMember AuthenticatedMember me, @RequestBody CommentUpdateRequest request) {
        return CommentResponse.from(changes.edit(broadcastId, commentId, me.memberId(), request.content()));
    }

    @Override
    @DeleteMapping("/{commentId:\\d+}")
    public ResponseEntity<Void> delete(@PathVariable long broadcastId, @PathVariable long commentId,
                                       @CurrentMember AuthenticatedMember me) {
        changes.delete(broadcastId, commentId, me.memberId());
        return ResponseEntity.noContent().build();
    }

    /** 수정의 flush와 삭제의 커밋에서 난 낙관적 잠금 실패만 409로 바꾼다. 다른 저장 장애는 공통 처리(500)다(CM-D017 (4)). */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleChangeConflict(OptimisticLockingFailureException ex) {
        CommentErrorCode error = CommentErrorCode.COMMENT_CHANGE_CONFLICT;
        ProblemDetail body = ProblemDetail.forStatusAndDetail(error.status(), error.detail());
        body.setProperty("code", error.code());
        return ResponseEntity.status(error.status()).body(body);
    }

    @ExceptionHandler(InvalidCommentContentException.class)
    public ResponseEntity<ProblemDetail> handleInvalidContent(InvalidCommentContentException ex) {
        return CommentContentProblems.of(ex);
    }
}
