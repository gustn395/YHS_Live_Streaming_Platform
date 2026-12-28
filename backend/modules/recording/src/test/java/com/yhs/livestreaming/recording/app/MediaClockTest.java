package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.app.MediaClock.Order;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** MediaMTX 시계와 Backend 단조 시계의 차이 범위로 하는 선후 판정(RC-D035). RC-T049의 규칙 몫이다. */
class MediaClockTest {

    private static final Instant T0 = Instant.parse("2026-12-27T09:00:00.500Z");

    private long nanos = Long.MAX_VALUE - 1_000; // 단조 시계는 어떤 값에서도 시작하고 넘칠 수 있다
    private final long origin = nanos;
    private Duration skew = Duration.ZERO;
    private final MediaClock clock = new MediaClock(() -> nanos);

    private void elapse(long millis) {
        nanos += Duration.ofMillis(millis).toNanos();
    }

    /** 지금 MediaMTX가 찍는 시각. */
    private Instant media() {
        return T0.plusNanos(nanos - origin).plus(skew);
    }

    /** 왕복 시간 동안 받은 응답. Date는 초 미만을 버린다. */
    private void sample(long roundTripMillis) {
        long sent = nanos;
        elapse(roundTripMillis / 2);
        Instant date = media().truncatedTo(ChronoUnit.SECONDS);
        elapse(roundTripMillis - roundTripMillis / 2);
        clock.record(date, sent, nanos);
    }

    private void samples(int count) {
        for (int i = 0; i < count; i++) {
            sample(10);
            elapse(9_990);
        }
    }

    private Order judge(Instant started, long since) {
        long seen = nanos;
        sample(10);
        return clock.judge(started, since, seen);
    }

    @ParameterizedTest
    @ValueSource(longs = {-3_600_000, -10_000, -400, 0, 400, 10_000, 3_600_000})
    void decidesInBothDirectionsRegardlessOfTheSkew(long skewMillis) {
        skew = Duration.ofMillis(skewMillis);
        samples(3);
        Instant before = media();
        elapse(3_000);
        long since = nanos;
        elapse(3_000);
        Instant after = media();
        elapse(100);

        assertThat(judge(before, since)).isEqualTo(Order.BEFORE);
        assertThat(judge(after, since)).isEqualTo(Order.AFTER);
    }

    /** 경계 가까이에서는 초 단위 정밀도 때문에 가릴 수 없다. 어떤 오프셋에서도 틀린 답은 내지 않는다. */
    @Test
    void neverAnswersWronglyNearTheBoundary() {
        int unknown = 0;
        for (int phase = 0; phase < 1_000; phase += 37) {
            for (int gap = -2_500; gap <= 2_500; gap += 125) {
                MediaClockTest t = new MediaClockTest();
                t.skew = Duration.ofMillis(phase);
                t.samples(2);
                long since = t.nanos + Duration.ofMillis(3_000).toNanos();
                t.elapse(3_000 + gap);
                Instant started = t.media();
                t.elapse(3_000);
                Order order = t.judge(started, since);
                assertThat(order).as("phase=%d gap=%d", phase, gap)
                        .isNotEqualTo(gap < 0 ? Order.AFTER : Order.BEFORE);
                unknown += order == Order.UNKNOWN ? 1 : 0;
                if (Math.abs(gap) > 2_100) {
                    assertThat(order).as("phase=%d gap=%d", phase, gap).isNotEqualTo(Order.UNKNOWN);
                }
            }
        }
        assertThat(unknown).isPositive();
    }

    @Test
    void aSampleTakenBeforeTheFileWasSeenIsNotEnough() {
        samples(3);
        long since = nanos;
        elapse(5_000);

        assertThat(clock.judge(media(), since, nanos)).isEqualTo(Order.UNKNOWN);
    }

    @Test
    void slowAnswersAreNotUsed() {
        samples(3);
        long since = nanos;
        elapse(5_000);
        Instant started = media();
        long seen = nanos;
        sample(1_001);

        assertThat(clock.judge(started, since, seen)).isEqualTo(Order.UNKNOWN);
    }

    @Test
    void doesNotApplyTheDifferenceToFilesOlderThanTheMeasurements() {
        Instant old = media();
        elapse(60_000);
        samples(3);
        long since = nanos;
        elapse(5_000);

        assertThat(judge(old, since)).as("재기 전의 파일").isEqualTo(Order.UNKNOWN);
    }

    /** 측정이 끊긴 사이(재시작·장애)에는 시계가 바뀌었을 수 있다. */
    @Test
    void doesNotApplyTheDifferenceAcrossAGap() {
        samples(3);
        Instant beforeGap = media();
        elapse(5_000);
        long since = nanos;
        elapse(31_000);

        assertThat(judge(beforeGap, since)).isEqualTo(Order.UNKNOWN);
    }

    @ParameterizedTest
    @ValueSource(longs = {-60_000, -2_500, 2_500, 60_000})
    void doesNotApplyTheDifferenceAcrossAClockChange(long jump) {
        samples(3);
        Instant beforeJump = media();
        elapse(3_000);
        long since = nanos;
        elapse(3_000);
        skew = skew.plusMillis(jump);
        sample(10);

        assertThat(judge(beforeJump, since)).isEqualTo(Order.UNKNOWN);

        samples((int) (Math.max(0, -jump) / 10_000) + 1);
        Instant afterJump = media();
        elapse(100);
        assertThat(judge(beforeJump, since)).as("바뀐 폭만큼 지난 뒤에도").isEqualTo(Order.UNKNOWN);
        assertThat(judge(afterJump, since)).as("이전 시계가 찍을 수 없던 시각이면 판정한다").isEqualTo(Order.AFTER);
    }

    /** 시계가 뒤로 가면 같은 시각이 두 번 나온다. 어느 쪽인지 모르는 동안에는 답하지 않는다. */
    @Test
    void timesTheOldClockCouldHaveStampedAreUnknown() {
        samples(3);
        long since = nanos;
        skew = Duration.ofMinutes(-1);
        sample(10);
        elapse(5_000);
        Instant repeated = media();
        elapse(100);

        assertThat(judge(repeated, since)).isEqualTo(Order.UNKNOWN);
    }

    /** 측정이 끊긴 사이에 뒤로 간 시계도 같다. */
    @Test
    void doesNotApplyTheDifferenceWhenTheClockWentBackDuringAGap() {
        samples(3);
        Instant beforeJump = media();
        elapse(1_000);
        long since = nanos;
        elapse(31_000);
        skew = Duration.ofSeconds(-40);
        sample(10);
        elapse(20_000);

        assertThat(judge(beforeJump, since)).isEqualTo(Order.UNKNOWN);
    }

    /** 한 번의 측정으로는 드러나지 않는 작은 변경은 범위를 넓혀 틀린 확정을 막는다. */
    @Test
    void smallChangesWidenTheRange() {
        samples(2);
        long since = nanos;
        elapse(1_300);
        skew = Duration.ofMillis(-700);
        samples(2);

        Instant started = T0.plusNanos(since - origin).minusMillis(300);
        assertThat(judge(started, since)).isNotEqualTo(Order.AFTER);
    }

    @Test
    void impossibleTimesAreUnknown() {
        samples(3);
        long since = nanos;
        assertThat(judge(media().plusSeconds(3_600), since)).isEqualTo(Order.UNKNOWN);
        assertThat(judge(Instant.parse("9999-12-31T23:59:59Z"), since)).isEqualTo(Order.UNKNOWN);
        assertThat(judge(Instant.parse("0001-01-01T00:00:00Z"), since)).isEqualTo(Order.UNKNOWN);
    }

    @Test
    void withoutAnySampleNothingIsKnown() {
        assertThat(clock.judge(media(), nanos, nanos)).isEqualTo(Order.UNKNOWN);
        assertThat(clock.hasSampleSince(nanos)).isFalse();
    }
}
