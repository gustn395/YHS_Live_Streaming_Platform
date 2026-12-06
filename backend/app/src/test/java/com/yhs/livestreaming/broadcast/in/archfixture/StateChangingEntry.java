package com.yhs.livestreaming.broadcast.in.archfixture;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.time.Instant;

/** 테스트 전용(BC-D072 (5)): 진입 계층이 app 계층을 거치지 않고 Entity 상태를 직접 바꾸는 위반을 검출한다. */
public class StateChangingEntry {

    void endDirectly(Broadcast broadcast) {
        broadcast.end(Instant.EPOCH);
    }
}
