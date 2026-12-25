package com.yhs.livestreaming.donation.app;

import java.time.Duration;

/** Outbox 재시도 간격(DN-D044 (1)). */
final class OutboxBackoff {

    private OutboxBackoff() {
    }

    /** 이번 시도가 실패하면 기다릴 시간. 최초 값부터 두 배씩 늘고 최대 값을 넘지 않는다. */
    static Duration afterAttempt(int previousAttempts, Duration initial, Duration max) {
        Duration delay = initial;
        for (int i = 0; i < previousAttempts && delay.compareTo(max) < 0; i++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(max) > 0 ? max : delay;
    }
}
