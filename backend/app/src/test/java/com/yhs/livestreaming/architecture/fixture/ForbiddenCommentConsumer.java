package com.yhs.livestreaming.architecture.fixture;

import com.yhs.livestreaming.comment.domain.Comment;

/** 테스트 전용: 다른 모듈에서 댓글 엔티티를 참조하면 경계 규칙이 거부해야 한다(G-D015, RF-02). */
public class ForbiddenCommentConsumer {

    public Long idOf(Comment comment) {
        return comment.getId();
    }
}
