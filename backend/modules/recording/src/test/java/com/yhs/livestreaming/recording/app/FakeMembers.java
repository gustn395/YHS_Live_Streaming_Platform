package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** 정하지 않은 회원은 ACTIVE다. */
public final class FakeMembers implements MemberQueryApi {

    public final Map<Long, MemberAccountStatus> statuses = new ConcurrentHashMap<>();

    @Override
    public Optional<MemberSummary> findById(long memberId) {
        return Optional.of(new MemberSummary(memberId, "n", "USER",
                statuses.getOrDefault(memberId, MemberAccountStatus.ACTIVE)));
    }

    @Override
    public List<MemberSummary> findAllByIds(Collection<Long> memberIds) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean isActive(long memberId) {
        throw new UnsupportedOperationException();
    }
}
