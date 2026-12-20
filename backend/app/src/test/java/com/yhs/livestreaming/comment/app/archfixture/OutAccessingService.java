package com.yhs.livestreaming.comment.app.archfixture;

import com.yhs.livestreaming.comment.out.CommentRepositoryAdapter;

/** 테스트 전용(G-D025 (1)): app 계층이 out 구현을 포트 없이 직접 참조하는 위반을 검출한다. */
public class OutAccessingService {

    private final CommentRepositoryAdapter adapter;

    OutAccessingService(CommentRepositoryAdapter adapter) {
        this.adapter = adapter;
    }
}
