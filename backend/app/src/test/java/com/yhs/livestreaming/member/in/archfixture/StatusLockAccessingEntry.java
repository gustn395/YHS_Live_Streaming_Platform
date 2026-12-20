package com.yhs.livestreaming.member.in.archfixture;

import com.yhs.livestreaming.member.app.profile.MemberStatusLockStore;

/**
 * 테스트 전용(G-D025, RF-02 ④): 이름에 Repository가 없어도 out 구현이 DB에 접근하는 영속 저장소 Port를 진입 계층이 직접 쓰면
 * 규칙이 잡아야 한다.
 */
public class StatusLockAccessingEntry {

    private final MemberStatusLockStore store;

    StatusLockAccessingEntry(MemberStatusLockStore store) {
        this.store = store;
    }
}
