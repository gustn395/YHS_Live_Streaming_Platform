package com.yhs.livestreaming.comment.in.archfixture;

import com.yhs.livestreaming.comment.domain.Comment;

/** 테스트 전용(G-D025 (2)): 같은 모듈의 진입 계층이 Entity를 읽기만 하는 것은 허용된다. */
public class CommentReadingEntry {

    String contentOf(Comment comment) {
        return comment.isDeleted() ? "" : comment.getContent();
    }
}
