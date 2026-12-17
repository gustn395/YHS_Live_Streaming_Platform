package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class LatencyHistogramTest {

    private static final long MILLI = 1_000_000;

    private final LatencyHistogram histogram = new LatencyHistogram();

    @Test
    void percentileIsTheUpperBoundOfItsBucket() {
        for (int ms = 1; ms <= 100; ms++) {
            histogram.record(ms * MILLI - 1);
        }

        assertThat(histogram.count()).isEqualTo(100);
        assertThat(histogram.percentileNanos(50)).isEqualTo(50 * MILLI);
        assertThat(histogram.percentileNanos(95)).isEqualTo(95 * MILLI);
        assertThat(histogram.percentileNanos(99)).isEqualTo(99 * MILLI);
    }

    @Test
    void valuesBeyondTheRangeAreCountedAndReportedAsTheMaximumInsteadOfBeingDropped() {
        for (int i = 0; i < 90; i++) {
            histogram.record(MILLI);
        }
        long huge = LatencyHistogram.RANGE_NANOS + 5_000 * MILLI;
        for (int i = 0; i < 10; i++) {
            histogram.record(huge);
        }

        assertThat(histogram.count()).isEqualTo(100);
        assertThat(histogram.overflowCount()).isEqualTo(10);
        assertThat(histogram.maxNanos()).isEqualTo(huge);
        assertThat(histogram.percentileNanos(95)).isEqualTo(huge);
    }

    /** n번째 기록이 n번째 구간의 값이면, 한 표본에서 읽은 호출 수와 최댓값은 언제나 같은 n이다. */
    @Test
    void lockStatisticsDescribeOneSampleWhileCallsAreStillRecorded() throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        Thread recording = new Thread(() -> {
            for (long n = 1; !stop.get() && n < 290_000; n++) {
                ServerMain.record(histogram, n * LatencyHistogram.BUCKET_NANOS);
                Thread.onSpinWait();
            }
        });
        recording.start();
        try {
            for (int i = 0; i < 20; i++) {
                String[] values = ServerMain.lockStatistics(histogram).split(" ");
                assertThat(Long.parseLong(values[4])).isEqualTo(Long.parseLong(values[0]) * LatencyHistogram.BUCKET_NANOS);
            }
        } finally {
            stop.set(true);
            recording.join();
        }
    }

    @Test
    void valueExactlyAtTheRangeIsOverflow() {
        histogram.record(LatencyHistogram.RANGE_NANOS - 1);
        histogram.record(LatencyHistogram.RANGE_NANOS);

        assertThat(histogram.overflowCount()).isEqualTo(1);
    }
}
