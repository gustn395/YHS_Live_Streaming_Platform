package chatload;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * 지연 분포. 0.1ms 구간 300,000개로 0 이상 30초 미만을 세므로 건수가 늘어도 메모리(약 2.4MB)가 일정하다. 30초 이상은 버리지 않고 따로 세고,
 * 분위수가 거기에 걸리면 실제 최댓값을 돌려준다. 분위수는 그 값이 든 구간의 위쪽 경계라 실제보다 최대 0.1ms 크다.
 */
public final class LatencyHistogram {

    public static final long BUCKET_NANOS = 100_000;
    public static final long RANGE_NANOS = 30_000_000_000L;

    private final AtomicLongArray buckets = new AtomicLongArray((int) (RANGE_NANOS / BUCKET_NANOS));
    private final AtomicLong overflow = new AtomicLong();
    private final AtomicLong max = new AtomicLong();

    public void record(long nanos) {
        if (nanos >= RANGE_NANOS) {
            overflow.incrementAndGet();
        } else {
            buckets.incrementAndGet((int) (Math.max(0, nanos) / BUCKET_NANOS));
        }
        if (nanos > max.get()) {
            max.accumulateAndGet(nanos, Math::max);
        }
    }

    public long count() {
        long total = overflow.get();
        for (int i = 0; i < buckets.length(); i++) {
            total += buckets.get(i);
        }
        return total;
    }

    public long overflowCount() {
        return overflow.get();
    }

    public long maxNanos() {
        return max.get();
    }

    /** 기록이 없으면 0이다. */
    public long percentileNanos(double percentile) {
        long rank = (long) Math.ceil(count() * percentile / 100);
        if (rank == 0) {
            return 0;
        }
        long seen = 0;
        for (int i = 0; i < buckets.length(); i++) {
            seen += buckets.get(i);
            if (seen >= rank) {
                return (i + 1) * BUCKET_NANOS;
            }
        }
        return max.get();
    }
}
