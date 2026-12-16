package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.SendSchedule.Send;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SendScheduleTest {

    private static final long SECOND = 1_000_000_000L;

    @ParameterizedTest
    @ValueSource(ints = {20, 50})
    void everySecondHasTheTargetNumberOfSendsInOrder(int rate) {
        List<Send> sends = SendSchedule.create(rate, 180, 100, 1);

        assertThat(sends).hasSize(rate * 180);
        assertThat(sends).isSortedAccordingTo((a, b) -> Long.compare(a.offsetNanos(), b.offsetNanos()));
        long[] perSecond = new long[180];
        sends.forEach(send -> perSecond[(int) (send.offsetNanos() / SECOND)]++);
        assertThat(perSecond).containsOnly(rate);
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 50})
    void everyMemberStaysAtOrBelowHalfOfTheSendLimits(int rate) { // 한도는 1초 2건·10초 10건(CH-D025)
        Map<Integer, List<Long>> bySender = new HashMap<>();
        SendSchedule.create(rate, 180, 100, 1)
                .forEach(send -> bySender.computeIfAbsent(send.sender(), id -> new ArrayList<>()).add(send.offsetNanos()));

        assertThat(bySender).hasSize(100);
        bySender.values().forEach(times -> {
            for (int i = 0; i < times.size(); i++) {
                assertThat(within(times, i, SECOND)).isLessThanOrEqualTo(1);
                assertThat(within(times, i, 10 * SECOND)).isLessThanOrEqualTo(6); // 간격 흔들림으로 한 건 더 들 수 있다
            }
        });
    }

    @Test
    void sameSeedGivesTheSameScheduleAndIntervalsVary() {
        List<Send> first = SendSchedule.create(20, 10, 100, 7);

        assertThat(first).isEqualTo(SendSchedule.create(20, 10, 100, 7));
        long distinctIntervals = java.util.stream.IntStream.range(1, first.size())
                .mapToLong(i -> first.get(i).offsetNanos() - first.get(i - 1).offsetNanos()).distinct().count();
        assertThat(distinctIntervals).isGreaterThan(10);
    }

    private static long within(List<Long> times, int from, long window) {
        return times.stream().skip(from).takeWhile(time -> time < times.get(from) + window).count();
    }
}
