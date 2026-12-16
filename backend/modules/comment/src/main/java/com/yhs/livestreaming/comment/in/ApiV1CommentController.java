package com.yhs.livestreaming.comment.in;

import com.yhs.livestreaming.comment.app.CommentCreateService;
import com.yhs.livestreaming.comment.app.CommentListService;
import com.yhs.livestreaming.comment.domain.InvalidCommentContentException;
import com.yhs.livestreaming.comment.in.dto.CommentCreateRequest;
import com.yhs.livestreaming.comment.in.dto.CommentPageResponse;
import com.yhs.livestreaming.comment.in.dto.CommentResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 댓글 REST(CM-W03 작성, CM-W04 공개 목록). global 보안 체인이 인증·CSRF를 먼저 검사하고(G-D004, G-D014), 작성자는 인증 주체에서만
 * 꺼낸다. 목록은 비로그인으로 부를 수 있다({@link CommentPublicEndpoints}).
 */
@RestController
@RequestMapping("/api/v1/broadcasts/{broadcastId:\\d+}/comments")
public class ApiV1CommentController implements ApiV1CommentSpec {

    private final CommentCreateService creation;
    private final CommentListService listing;

    ApiV1CommentController(CommentCreateService creation, CommentListService listing) {
        this.creation = creation;
        this.listing = listing;
    }

    /** 댓글 단건 조회 API가 없어 {@code Location}을 넣지 않는다(CM-D012). */
    @Override
    @PostMapping
    public ResponseEntity<CommentResponse> create(@PathVariable long broadcastId, @CurrentMember AuthenticatedMember me,
                                                  @RequestBody CommentCreateRequest request) {
        CommentResponse body = CommentResponse.from(creation.create(broadcastId, me.memberId(), request.content()));
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    @Override
    @GetMapping
    public CommentPageResponse list(@PathVariable long broadcastId, @RequestParam(required = false) Integer page,
                                    @RequestParam(required = false) Integer size) {
        return CommentPageResponse.from(listing.list(broadcastId, page, size));
    }

    @ExceptionHandler(InvalidCommentContentException.class)
    public ResponseEntity<ProblemDetail> handleInvalidContent(InvalidCommentContentException ex) {
        return CommentContentProblems.of(ex);
    }
}
