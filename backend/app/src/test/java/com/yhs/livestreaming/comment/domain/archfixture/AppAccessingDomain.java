package com.yhs.livestreaming.comment.domain.archfixture;

import com.yhs.livestreaming.comment.app.CommentDetail;

/** 테스트 전용(G-D025 (1)): domain이 바깥 계층(app)에 의존하는 위반을 검출한다. */
public class AppAccessingDomain {

    String nicknameOf(CommentDetail detail) {
        return detail.authorNickname();
    }
}
