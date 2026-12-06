package com.yhs.livestreaming.broadcast.in.archfixture;

import com.yhs.livestreaming.broadcast.app.BroadcastRepository;

/** 테스트 전용(BC-D072 (5)): 진입 계층이 저장소에 직접 접근하는 위반을 검출한다. */
public class RepositoryAccessingEntry {

    private final BroadcastRepository broadcasts;

    RepositoryAccessingEntry(BroadcastRepository broadcasts) {
        this.broadcasts = broadcasts;
    }

    boolean exists(long id) {
        return broadcasts.findActiveById(id).isPresent();
    }
}
