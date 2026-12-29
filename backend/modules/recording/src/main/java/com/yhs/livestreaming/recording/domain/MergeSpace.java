package com.yhs.livestreaming.recording.domain;

import java.util.OptionalLong;

/** 병합이 진행 중 녹화의 공간을 쓰지 않게 하는 판정(RC-D046 (1)·(3)·(4)). 병합마다 하나를 쓴다. 단위는 10진이다. */
public class MergeSpace {

    private static final long GB = 1_000_000_000L;
    private static final long WHILE_RECORDING = 10 * GB;
    private static final long WHILE_IDLE = 2 * GB;
    private static final long START_MARGIN = GB;
    private static final long MIN_REMAINING = GB / 2;
    private static final int MAX_FAILURES = 3;

    private final long expected;
    private int failures;

    public MergeSpace(long inputBytes) {
        this.expected = expectedOf(inputBytes);
    }

    private static long expectedOf(long inputBytes) {
        return (inputBytes * 11 + 9) / 10;
    }

    /** @param idle 진행 중인 녹화가 없음을 확인했는지 */
    public static boolean canStart(OptionalLong usable, long inputBytes, boolean idle) {
        return usable.isPresent() && usable.getAsLong() - expectedOf(inputBytes) >= floor(idle) + START_MARGIN;
    }

    /** 병합 중 1초마다 부른다. */
    public boolean mustStop(OptionalLong usable, long written, boolean idle) {
        if (usable.isEmpty()) {
            return ++failures >= MAX_FAILURES;
        }
        failures = 0;
        return usable.getAsLong() - Math.max(MIN_REMAINING, expected - written) < floor(idle);
    }

    private static long floor(boolean idle) {
        return idle ? WHILE_IDLE : WHILE_RECORDING;
    }
}
