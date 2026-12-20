package com.yhs.livestreaming.comment.in.archfixture;

import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.CommentContent;

/** 테스트 전용(G-D025 (2), BC-D072 (5) 형식): 진입 계층이 Comment 상태를 직접 바꾸는 위반을 검출한다. */
public class CommentEditingEntry {

    boolean edit(Comment comment, CommentContent content) {
        return comment.edit(content);
    }
}
