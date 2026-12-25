package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** DN-T049·T050·T054: 다음 조회 시각(DN-D033 (1), DN-D034 (4), DN-D038). */
class LookupScheduleTest {

    private static final Instant COMPLETED = Instant.parse("2026-12-25T00:00:00Z");
    private static final Instant DEADLINE = COMPLETED.plus(Duration.ofDays(30));

    @ParameterizedTest
    @CsvSource({"0,30", "1,60", "2,120", "3,240", "10,30720", "11,61440", "12,86400", "13,86400", "63,86400", "64,86400",
            "2147483647,86400"})
    void theDelayDoublesFromThirtySecondsUpToADay(int previousLookups, long seconds) {
        assertThat(LookupSchedule.afterUnknownLookup(previousLookups)).isEqualTo(Duration.ofSeconds(seconds));
    }

    @Test
    void completedOrdersAreCheckedDailyForThirtyDays() {
        assertThat(LookupSchedule.nextForCompleted(COMPLETED, COMPLETED)).isEqualTo(COMPLETED.plus(Duration.ofDays(1)));
        assertThat(LookupSchedule.nextForCompleted(COMPLETED, COMPLETED.plus(Duration.ofDays(30)))).isNull();
    }

    /** 주기마다 조금씩 늦게 조회해도 마지막 한 시간의 조회가 기한 안에서 모두 이뤄진다. */
    @Test
    void pollingDelaysDoNotDropTheLastDay() {
        List<Instant> lookups = new ArrayList<>();
        Instant next = LookupSchedule.nextForCompleted(COMPLETED, COMPLETED);
        while (next != null) {
            Instant lookedUpAt = next.plusSeconds(29);
            lookups.add(lookedUpAt);
            next = LookupSchedule.nextForCompleted(COMPLETED, lookedUpAt);
        }

        assertThat(lookups).as("매일 29번 + 마지막 한 시간 4번").hasSize(29 + 4);
        assertThat(lookups.subList(29, 33)).allSatisfy(lookup -> assertThat(lookup)
                .isBetween(DEADLINE.minus(Duration.ofHours(1)), DEADLINE));
    }

    /** 기한까지 남은 시간 → 다음 조회 때 남은 시간. 다음 조회가 기한 이상이면 예약하지 않는다. */
    @ParameterizedTest
    @CsvSource(nullValues = "없음", value = {"P1DT1H,PT1H", "P1D,PT1H", "PT1H0.000001S,PT1H", "PT1H,PT45M", "PT45M,PT30M",
            "PT30M,PT15M", "PT15M0.000001S,PT0.000001S", "PT15M,없음", "PT0.000001S,없음", "PT0S,없음", "PT-1S,없음"})
    void theLastHourIsRetriedEveryFifteenMinutesBeforeTheDeadline(Duration left, Duration nextLeft) {
        assertThat(LookupSchedule.nextForCompleted(COMPLETED, DEADLINE.minus(left)))
                .isEqualTo(nextLeft == null ? null : DEADLINE.minus(nextLeft));
    }
}
