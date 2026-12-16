package com.yhs.livestreaming.comment.app;

import com.yhs.livestreaming.comment.domain.Comment;

/** 댓글과 작성자 닉네임. 닉네임은 저장하지 않고 member 공개 계약으로 조회한 값이다(CM-D012). */
public record CommentDetail(Comment comment, String authorNickname) {
}
