package com.yhs.livestreaming.broadcast.in.archfixture;

import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import java.util.UUID;

/** 테스트 전용(BC-D072 (5)): 허용 — app 서비스로 처리하고 Entity는 getter·순수 판정만, Enum 참조. */
public class ReadingEntry {

    private final BroadcastService broadcasts;

    ReadingEntry(BroadcastService broadcasts) {
        this.broadcasts = broadcasts;
    }

    String describe(long id, long memberId, UUID session) {
        Broadcast broadcast = broadcasts.getOwned(id, memberId);
        boolean live = broadcast.getStatus() == BroadcastStatus.LIVE;
        return broadcast.getTitle() + live + broadcast.isDeletableStatus() + broadcast.hasUsedStreamSession(session);
    }
}
