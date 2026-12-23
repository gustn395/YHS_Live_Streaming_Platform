package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/** 화면의 복구 한도(FE-D167 (4)): 쪽마다가 아니라 전체 15초, 최대 10쪽. 시각은 대역으로 준다. */
class HistoryRecoveryTest {

    private long now = 1_000;

    private static String page(long id, Long next) {
        return "{\"items\":[{\"messageId\":" + id + "}],\"nextCursor\":" + next + "}";
    }

    @Test
    void everyPageGetsOnlyTheTimeLeftOfTheWholeRecovery() throws Exception {
        List<Long> limits = new ArrayList<>();
        HistoryRecovery.Recovered recovered = HistoryRecovery.recover((after, limit) -> {
            limits.add(limit);
            now += TimeUnit.SECONDS.toNanos(6);
            return after == 0 ? page(1, 1L) : page(2, null);
        }, 0, () -> now);

        assertThat(limits).containsExactly(TimeUnit.SECONDS.toNanos(15), TimeUnit.SECONDS.toNanos(9));
        assertThat(recovered.messageIds()).containsExactlyInAnyOrder(1L, 2L);
        assertThat(recovered.finishedNanos()).isEqualTo(1_000 + TimeUnit.SECONDS.toNanos(12));
    }

    /** 요청이 시간 안에 끝났다고 해도 받은 시각이 마감을 넘었으면 복구한 것이 아니다. */
    @Test
    void lastPageAtTheDeadlineIsNotARecovery() {
        assertThatThrownBy(() -> HistoryRecovery.recover((after, limit) -> {
            now += HistoryRecovery.LIMIT_NANOS;
            return page(1, null);
        }, 0, () -> now)).hasMessage("전체 15초 초과");
    }

    @Test
    void requestTimeoutIsReportedAsTheWholeLimit() {
        assertThatThrownBy(() -> HistoryRecovery.recover((after, limit) -> {
            throw new TimeoutException();
        }, 0, () -> now)).hasMessage("전체 15초 초과");
    }

    @Test
    void stopsAfterTenPages() throws Exception {
        List<Long> loaded = new ArrayList<>();
        assertThatThrownBy(() -> HistoryRecovery.recover((after, limit) -> {
            loaded.add(after);
            return page(after + 1, loaded.size() < 20 ? after + 1 : null);
        }, 0, () -> now)).hasMessage("10쪽 초과");
        assertThat(loaded).hasSize(10);

        loaded.clear();
        assertThat(HistoryRecovery.recover((after, limit) -> {
            loaded.add(after);
            return page(after + 1, loaded.size() < 10 ? after + 1 : null);
        }, 0, () -> now).messageIds()).as("열 번째 쪽에서 끝나면 복구다").hasSize(10);
    }
}
