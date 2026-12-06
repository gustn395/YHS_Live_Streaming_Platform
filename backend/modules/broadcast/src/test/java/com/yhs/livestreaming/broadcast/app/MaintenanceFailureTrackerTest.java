package com.yhs.livestreaming.broadcast.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * BC-T068: 자동 종료·대사 실패 기록(BC-D065). 지수 백오프(5초→최대 300초), 같은 대상 연속 8회 실패 시 포기, 처리 대상(중단 주기·조회 세션)이
 * 바뀌거나 사라지거나 성공하면 기록 제거.
 */
class MaintenanceFailureTrackerTest {

    private static final Instant T0 = Instant.parse("2026-12-05T06:00:00Z");
    private static final Instant CYCLE_1 = T0.minusSeconds(10);
    private static final Instant CYCLE_2 = T0.plusSeconds(500);

    private final MovableClock clock = new MovableClock(T0);
    private final MaintenanceFailureTracker<Object> tracker = new MaintenanceFailureTracker<>("test", clock);

    @Test
    void untrackedTargetIsNotExcluded() {
        assertThat(tracker.isExcluded(1L, CYCLE_1)).isFalse();
        assertThat(tracker.excludedTargets()).isEmpty();
        assertThat(tracker.trackedIds()).isEmpty();
    }

    @Test
    void failuresBackOffExponentiallyUpToFiveMinutes() {
        long[] expectedDelays = {5, 10, 20, 40, 80, 160, 300};
        for (long delay : expectedDelays) {
            assertThat(tracker.recordFailure(1L, CYCLE_1)).isFalse();
            assertThat(tracker.isExcluded(1L, CYCLE_1)).isTrue();
            assertThat(tracker.excludedTargets()).containsExactly(Map.entry(1L, CYCLE_1));
            clock.advance(Duration.ofSeconds(delay).minusNanos(1_000));
            assertThat(tracker.isExcluded(1L, CYCLE_1)).as("%d초 직전", delay).isTrue();
            clock.advance(Duration.ofNanos(1_000));
            assertThat(tracker.isExcluded(1L, CYCLE_1)).as("%d초 경과", delay).isFalse();
            assertThat(tracker.excludedTargets()).isEmpty();
        }
    }

    @Test
    void eighthConsecutiveFailureGivesUpUntilRestart() {
        for (int i = 1; i <= 7; i++) {
            assertThat(tracker.recordFailure(1L, CYCLE_1)).isFalse();
            clock.advance(Duration.ofMinutes(5));
        }

        assertThat(tracker.recordFailure(1L, CYCLE_1)).isTrue();

        clock.advance(Duration.ofDays(1));
        assertThat(tracker.isExcluded(1L, CYCLE_1)).isTrue();
        assertThat(tracker.excludedTargets()).containsExactly(Map.entry(1L, CYCLE_1));
    }

    @Test
    void failureOfDifferentTargetStartsNewCount() {
        for (int i = 1; i <= 7; i++) {
            tracker.recordFailure(1L, CYCLE_1);
            clock.advance(Duration.ofMinutes(5));
        }

        // 새 중단 주기는 이전 주기의 실패 횟수를 이어받지 않는다.
        assertThat(tracker.recordFailure(1L, CYCLE_2)).isFalse();
        assertThat(tracker.isExcluded(1L, CYCLE_1)).isFalse();
        clock.advance(Duration.ofSeconds(5));
        assertThat(tracker.isExcluded(1L, CYCLE_2)).isFalse();
    }

    @Test
    void givenUpRecordOfPreviousCycleDoesNotExcludeNewCycle() {
        for (int i = 1; i <= 8; i++) {
            tracker.recordFailure(1L, CYCLE_1);
            clock.advance(Duration.ofMinutes(5));
        }

        assertThat(tracker.isExcluded(1L, CYCLE_2)).isFalse();
    }

    @Test
    void clearRemovesRecord() {
        tracker.recordFailure(1L, CYCLE_1);

        tracker.clear(1L);

        assertThat(tracker.isExcluded(1L, CYCLE_1)).isFalse();
        assertThat(tracker.trackedIds()).isEmpty();
    }

    @Test
    void retainOnlyDropsVanishedAndChangedTargets() {
        tracker.recordFailure(1L, CYCLE_1); // 그대로 남음
        tracker.recordFailure(2L, CYCLE_1); // 대상 소멸(종료·삭제)
        tracker.recordFailure(3L, CYCLE_1); // 새 중단 주기로 바뀜
        for (int i = 1; i <= 8; i++) {
            tracker.recordFailure(4L, CYCLE_1); // 포기했어도 소멸하면 지운다
        }

        tracker.retainOnly(Map.of(1L, CYCLE_1, 3L, CYCLE_2));

        assertThat(tracker.trackedIds()).containsExactly(1L);
    }

    /** 시각을 앞으로 옮길 수 있는 테스트용 Clock. */
    static final class MovableClock extends Clock {
        private Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
