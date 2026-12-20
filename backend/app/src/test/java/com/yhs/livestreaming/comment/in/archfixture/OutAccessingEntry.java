package com.yhs.livestreaming.comment.in.archfixture;

import com.yhs.livestreaming.comment.out.CommentRepositoryAdapter;

/** 테스트 전용(G-D025 (1)): 진입 계층(in)이 나가는 어댑터(out)를 직접 참조하는 위반을 검출한다. */
public class OutAccessingEntry {

    private final CommentRepositoryAdapter adapter;

    OutAccessingEntry(CommentRepositoryAdapter adapter) {
        this.adapter = adapter;
    }
}
