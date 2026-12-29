package com.yhs.livestreaming.recording.domain;

/** 공간이 부족해 미룬 녹화를 다시 시작할 때(RC-D046 (6)). 시각은 단조 시계의 나노초다. */
public class SpaceWait {

    private static final long SECOND = 1_000_000_000L;
    private static final long MIN_WAIT = 300 * SECOND;
    private static final long CHECK_INTERVAL = 10 * SECOND;
    private static final int REQUIRED = 3;

    private final long since;
    private long lastGood;
    private int good;

    public SpaceWait(long since) {
        this.since = since;
    }

    /**
     * @param enough 지금 시작 조건을 만족하는지
     * @return 다시 시작해도 되는지
     */
    public boolean check(boolean enough, long now) {
        if (!enough || now - since < MIN_WAIT) {
            good = 0;
            return false;
        }
        if (good > 0 && now - lastGood < CHECK_INTERVAL) {
            return false;
        }
        lastGood = now;
        return ++good >= REQUIRED;
    }
}
