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

    /** 방송당 한도 4GB의 1.1배. 예상 크기를 전혀 모를 때의 초기 추정값이고 안전한 상한이 아니다(RC-D066 (6)). */
    private static final long UNKNOWN_EXPECTED = 4_400_000_000L;

    private final long expected;
    private final long reserved;
    private int failures;

    /** @param reserved 종료를 확인하지 못한 다른 병합이 더 쓸 수 있는 양({@link #remainingOf}의 합) */
    public MergeSpace(long inputBytes, long reserved) {
        this.expected = expectedOf(inputBytes);
        this.reserved = reserved;
    }

    /**
     * 다른 병합 하나가 더 쓸 수 있는 양(RC-D065 (4)).
     *
     * @param expected 예상 결과 크기. 모르면 null
     * @param written  이미 쓴 크기. 모르면 null이고 빼지 않는다
     */
    public static long remainingOf(Long expected, Long written) {
        return Math.max(MIN_REMAINING, (expected == null ? UNKNOWN_EXPECTED : expected) - (written == null ? 0 : written));
    }

    /** 입력에서 어림한 결과 크기. */
    public static long expectedOf(long inputBytes) {
        return (inputBytes * 11 + 9) / 10;
    }

    /**
     * @param idle     진행 중인 녹화가 없음을 확인했는지
     * @param reserved 생성자의 reserved와 같다
     */
    public static boolean canStart(OptionalLong usable, long inputBytes, boolean idle, long reserved) {
        return usable.isPresent() && usable.getAsLong() - expectedOf(inputBytes) - reserved >= floor(idle) + START_MARGIN;
    }

    /** 병합 중 1초마다 부른다. */
    public boolean mustStop(OptionalLong usable, long written, boolean idle) {
        if (usable.isEmpty()) {
            return ++failures >= MAX_FAILURES;
        }
        failures = 0;
        return usable.getAsLong() - Math.max(MIN_REMAINING, expected - written) - reserved < floor(idle);
    }

    private static long floor(boolean idle) {
        return idle ? WHILE_IDLE : WHILE_RECORDING;
    }
}
