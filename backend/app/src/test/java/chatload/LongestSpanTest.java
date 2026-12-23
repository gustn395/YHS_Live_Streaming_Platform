package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** DB 연결을 기다리는 스레드가 있는 상태가 얼마나 이어졌는지. */
class LongestSpanTest {

    @Test
    void measuresTheLongestUnbrokenPositiveSpanAndTheMaximum() {
        LongestSpan span = new LongestSpan();
        long[][] samples = {{0, 0}, {10, 3}, {20, 7}, {30, 0}, {40, 1}, {50, 1}, {60, 1}, {70, 0}};
        for (long[] sample : samples) {
            span.sample(sample[0], (int) sample[1]);
        }

        assertThat(span.longest()).as("40에서 시작해 0을 본 70까지").isEqualTo(30);
        assertThat(span.max()).isEqualTo(7);
    }

    @Test
    void countsASpanThatHasNotEnded() {
        LongestSpan span = new LongestSpan();
        span.sample(0, 2);
        span.sample(25, 2);

        assertThat(span.longest()).isEqualTo(25);
    }
}
