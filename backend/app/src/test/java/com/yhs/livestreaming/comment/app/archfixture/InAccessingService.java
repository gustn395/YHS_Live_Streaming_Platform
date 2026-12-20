package com.yhs.livestreaming.comment.app.archfixture;

import com.yhs.livestreaming.comment.in.dto.CommentResponse;

/** 테스트 전용(G-D025 (1)): app 계층이 진입 계층(in) 타입에 의존하는 위반을 검출한다. */
public class InAccessingService {

    Long idOf(CommentResponse response) {
        return response.id();
    }
}
