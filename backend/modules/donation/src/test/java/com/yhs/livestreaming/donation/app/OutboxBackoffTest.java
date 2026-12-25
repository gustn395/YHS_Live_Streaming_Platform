package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** DN-T056: 재시도 간격은 최초 값부터 두 배씩 늘고 최대 값을 넘지 않는다(DN-D044 (1)). */
class OutboxBackoffTest {

    private static final Duration INITIAL = Duration.ofSeconds(5);
    private static final Duration MAX = Duration.ofMinutes(10);

    @Test
    void doublesFromTheInitialDelayUpToTheMaximum() {
        assertThat(IntStream.range(0, 9).mapToLong(n -> OutboxBackoff.afterAttempt(n, INITIAL, MAX).toSeconds()))
                .containsExactly(5L, 10L, 20L, 40L, 80L, 160L, 320L, 600L, 600L);
    }

    @Test
    void neverOverflowsHoweverManyAttempts() {
        assertThat(OutboxBackoff.afterAttempt(Integer.MAX_VALUE, INITIAL, MAX)).isEqualTo(MAX);
        assertThat(OutboxBackoff.afterAttempt(62, Duration.ofDays(300), Duration.ofDays(365))).isEqualTo(Duration.ofDays(365));
        assertThat(OutboxBackoff.afterAttempt(40, Duration.ofMillis(1), Duration.ofDays(365))).isEqualTo(Duration.ofDays(365));
    }
}
