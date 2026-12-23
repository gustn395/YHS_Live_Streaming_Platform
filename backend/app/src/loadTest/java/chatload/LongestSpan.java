package chatload;

/** 표본 값이 0보다 큰 상태가 끊기지 않고 이어진 가장 긴 시간과 최댓값. 시각 단위는 호출자가 정한다. */
final class LongestSpan {

    private long since;
    private boolean positive;
    private long longest;
    private int max;

    synchronized void sample(long time, int value) {
        if (positive) {
            longest = Math.max(longest, time - since);
        } else {
            since = time;
        }
        positive = value > 0;
        max = Math.max(max, value);
    }

    synchronized long longest() {
        return longest;
    }

    synchronized int max() {
        return max;
    }
}
