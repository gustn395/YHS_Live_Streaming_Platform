package com.yhs.livestreaming.comment.in;

import com.yhs.livestreaming.comment.app.CommentCreateService;
import com.yhs.livestreaming.comment.domain.InvalidCommentContentException;
import com.yhs.livestreaming.comment.in.dto.CommentCreateRequest;
import com.yhs.livestreaming.comment.in.dto.CommentResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 댓글 REST(CM-W03 작성). global 보안 체인이 인증·CSRF를 먼저 검사하고(G-D004, G-D014), 작성자는 인증 주체에서만 꺼낸다. */
@RestController
@RequestMapping("/api/v1/broadcasts/{broadcastId:\\d+}/comments")
public class ApiV1CommentController implements ApiV1CommentSpec {

    private final CommentCreateService creation;

    ApiV1CommentController(CommentCreateService creation) {
        this.creation = creation;
    }

    /** 댓글 단건 조회 API가 없어 {@code Location}을 넣지 않는다(CM-D012). */
    @Override
    @PostMapping
    public ResponseEntity<CommentResponse> create(@PathVariable long broadcastId, @CurrentMember AuthenticatedMember me,
                                                  @RequestBody CommentCreateRequest request) {
        CommentResponse body = CommentResponse.from(creation.create(broadcastId, me.memberId(), request.content()));
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    @ExceptionHandler(InvalidCommentContentException.class)
    public ResponseEntity<ProblemDetail> handleInvalidContent(InvalidCommentContentException ex) {
        return CommentContentProblems.of(ex);
    }
}
