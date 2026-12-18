package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.SendSchedule.Send;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RetryPlanTest {

    private static final long SECOND = 1_000_000_000L;
    private static final int SENDERS = 100;

    @Test
    void aboutFivePercentOfSlotsAreRetriesSpreadOverAllSenders() {
        int slots = 80 * 180;
        List<Integer> retries = IntStream.range(0, slots).filter(slot -> RetryPlan.isRetrySlot(slot, SENDERS)).boxed()
                .toList();

        assertThat(retries).hasSize(slots / 20);
        assertThat(retries.stream().map(slot -> slot % SENDERS).distinct()).hasSize(SENDERS);
    }

    @Test
    void retryUsesTheSendersLatestResendableMessage() {
        int slot = IntStream.range(500, 1_000).filter(each -> RetryPlan.isRetrySlot(each, SENDERS)).findFirst()
                .orElseThrow();

        assertThat(RetryPlan.original(slot, SENDERS, message -> true)).isEqualTo(slot - SENDERS);
        assertThat(RetryPlan.original(slot, SENDERS, message -> message <= slot - 2 * SENDERS))
                .isEqualTo(slot - 2 * SENDERS);
        assertThat(RetryPlan.original(slot, SENDERS, message -> false)).isEqualTo(-1);
    }

    /** 재전송을 포함한 모든 요청이 일정의 자리 하나씩을 쓰므로, 일정 자체가 제한 안이면 된다. */
    @ParameterizedTest
    @ValueSource(ints = {20, 50, 80})
    void scheduleIncludingRetriesStaysWithinTheSendLimit(int rate) {
        long[] started = SendSchedule.create(rate, 180, SENDERS, 2).stream().mapToLong(Send::offsetNanos).toArray();

        assertThat(RetryPlan.withinSendLimit(started, SENDERS)).isTrue();
    }

    @Test
    void moreThanTwoInOneSecondOrTenInTenSecondsIsOverTheLimit() {
        long base = 5 * SECOND;
        assertThat(RetryPlan.withinSendLimit(new long[] {base, base + 1, 0}, 1)).isTrue();
        assertThat(RetryPlan.withinSendLimit(new long[] {base, base + 1, base + SECOND / 2}, 1)).isFalse();
        assertThat(RetryPlan.withinSendLimit(new long[] {base, base + 1, base + SECOND}, 1)).isTrue();

        long[] eleven = IntStream.range(0, 11).mapToLong(i -> base + i * 900_000_000L).toArray();
        assertThat(RetryPlan.withinSendLimit(eleven, 1)).isFalse();
        assertThat(RetryPlan.withinSendLimit(java.util.Arrays.copyOf(eleven, 10), 1)).isTrue();
        assertThat(RetryPlan.withinSendLimit(new long[] {base, base, base, base}, 2)).isTrue(); // 회원별로 센다
    }
}
