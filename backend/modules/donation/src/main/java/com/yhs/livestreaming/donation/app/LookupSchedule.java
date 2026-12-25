package com.yhs.livestreaming.donation.app;

import java.time.Duration;
import java.time.Instant;

/** 다음 결제 조회 시각의 기준(DN-D033 (1), DN-D034 (4), DN-D038). */
final class LookupSchedule {

    private static final Duration FIRST_DELAY = Duration.ofSeconds(30);
    private static final Duration MAX_DELAY = Duration.ofHours(24);
    /** 이 횟수부터는 두 배로 늘린 값이 항상 상한을 넘는다. 시프트가 넘치지 않게 한다. */
    private static final int MAX_DOUBLINGS = 12;
    private static final Duration COMPLETED_INTERVAL = Duration.ofDays(1);
    private static final Duration COMPLETED_PERIOD = Duration.ofDays(30);
    /** 기한 전 이 구간에서는 짧은 간격으로 다시 조회한다. 하루 간격이면 마지막 조회가 실패했을 때 다음 기회가 없다(DN-D038). */
    private static final Duration FINAL_WINDOW = Duration.ofHours(1);
    private static final Duration FINAL_INTERVAL = Duration.ofMinutes(15);

    private LookupSchedule() {
    }

    /** UNKNOWN 주문의 다음 조회까지 기다릴 시간. 30초부터 두 배씩 늘고 24시간을 넘지 않는다. */
    static Duration afterUnknownLookup(int previousLookups) {
        Duration delay = FIRST_DELAY.multipliedBy(1L << Math.min(previousLookups, MAX_DOUBLINGS));
        return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
    }

    /** 완료 거래의 다음 조회 시각. 기한(확정 뒤 30일) 이상이 되면 null이고, 이번이 마지막 조회다. */
    static Instant nextForCompleted(Instant completedAt, Instant now) {
        Instant deadline = completedAt.plus(COMPLETED_PERIOD);
        Instant finalWindow = deadline.minus(FINAL_WINDOW);
        if (now.isBefore(finalWindow)) {
            Instant nextDay = now.plus(COMPLETED_INTERVAL);
            return nextDay.isBefore(finalWindow) ? nextDay : finalWindow;
        }
        Instant retry = now.plus(FINAL_INTERVAL);
        return retry.isBefore(deadline) ? retry : null;
    }

    /** 확정 뒤 자동 조회 기간(30일)이 지났는지. */
    static boolean isCompletedPeriodOver(Instant completedAt, Instant at) {
        return at.isAfter(completedAt.plus(COMPLETED_PERIOD));
    }
}
