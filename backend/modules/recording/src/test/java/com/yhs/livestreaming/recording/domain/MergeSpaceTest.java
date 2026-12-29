package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** 병합의 디스크 보호(RC-D046, RC-T059). 단위는 GB(10진)다. */
class MergeSpaceTest {

    private static final long GB = 1_000_000_000L;

    private static OptionalLong gb(double value) {
        return OptionalLong.of(Math.round(value * GB));
    }

    @Test
    void startsOnlyWithOneMoreGigabyteThanTheFloor() {
        assertThat(MergeSpace.canStart(gb(15.4), 4 * GB, false)).as("10 + 4.4 + 1").isTrue();
        assertThat(MergeSpace.canStart(OptionalLong.of(15_399_999_999L), 4 * GB, false)).isFalse();
        assertThat(MergeSpace.canStart(gb(7.4), 4 * GB, true)).as("녹화가 없으면 2 + 4.4 + 1").isTrue();
        assertThat(MergeSpace.canStart(OptionalLong.of(7_399_999_999L), 4 * GB, true)).isFalse();
        assertThat(MergeSpace.canStart(OptionalLong.empty(), 1, true)).isFalse();
    }

    @Test
    void stopsWhenTheRestWouldBreakTheFloor() {
        MergeSpace space = new MergeSpace(4 * GB);
        assertThat(space.mustStop(gb(12.4), 2 * GB, false)).as("남은 2.4를 써도 10").isFalse();
        assertThat(space.mustStop(OptionalLong.of(12_399_999_999L), 2 * GB, false)).isTrue();
        assertThat(space.mustStop(gb(4.4), 2 * GB, true)).isFalse();
        assertThat(space.mustStop(gb(4.4), 2 * GB, false)).as("녹화가 시작되면 바로 10").isTrue();
    }

    @Test
    void keepsHalfAGigabyteEvenBeyondTheExpectedSize() {
        MergeSpace space = new MergeSpace(4 * GB);
        assertThat(space.mustStop(gb(10.5), 9 * GB, false)).isFalse();
        assertThat(space.mustStop(OptionalLong.of(10_499_999_999L), 9 * GB, false)).isTrue();
    }

    @Test
    void stopsAfterThreeFailedReadsInARow() {
        MergeSpace space = new MergeSpace(GB);
        assertThat(space.mustStop(OptionalLong.empty(), 0, true)).isFalse();
        assertThat(space.mustStop(OptionalLong.empty(), 0, true)).isFalse();
        assertThat(space.mustStop(gb(100), 0, true)).isFalse();
        assertThat(space.mustStop(OptionalLong.empty(), 0, true)).isFalse();
        assertThat(space.mustStop(OptionalLong.empty(), 0, true)).isFalse();
        assertThat(space.mustStop(OptionalLong.empty(), 0, true)).isTrue();
    }

    /** 5분이 지나고 10초 간격으로 세 번 이어서 조건을 만족해야 다시 시작한다. */
    @Test
    void waitsFiveMinutesAndThreeGoodChecks() {
        SpaceWait wait = new SpaceWait(0);
        assertThat(wait.check(true, seconds(290))).as("5분 전의 확인은 세지 않는다").isFalse();
        assertThat(wait.check(true, seconds(300))).isFalse();
        assertThat(wait.check(true, seconds(309))).as("10초가 안 됐다").isFalse();
        assertThat(wait.check(true, seconds(310))).isFalse();
        assertThat(wait.check(false, seconds(320))).isFalse();
        assertThat(wait.check(true, seconds(330))).isFalse();
        assertThat(wait.check(true, seconds(340))).isFalse();
        assertThat(wait.check(true, seconds(350))).isTrue();
    }

    private static long seconds(long value) {
        return value * 1_000_000_000L;
    }
}
