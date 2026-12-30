package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.recording.app.ReplayRepository.Unfilled;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 종료 시각 채우기 한 회차(RC-T081). 녹화 ID와 방송 ID를 같게 둔다. */
class BroadcastEndBackfillServiceTest {

    private static final Instant ENDED = Instant.parse("2026-12-01T00:00:00Z");

    private final ReplayRepository replays = mock(ReplayRepository.class);
    private final BroadcastInfoQueryApi broadcasts = mock(BroadcastInfoQueryApi.class);
    private final BroadcastEndBackfillService service = new BroadcastEndBackfillService(replays, broadcasts);

    private final Map<Long, Instant> stored = new TreeMap<>();
    private final List<List<Long>> asked = new ArrayList<>();
    /** 계약이 값을 주지 않는 방송(삭제됨). */
    private final List<Long> gone = new ArrayList<>();
    private Consumer<Collection<Long>> beforeAnswer = ids -> { };

    @BeforeEach
    void inMemory() {
        when(replays.findMaxUnfilledId()).thenAnswer(call -> stored.entrySet().stream()
                .filter(row -> row.getValue() == null).mapToLong(Map.Entry::getKey).max().orElse(0));
        when(replays.findUnfilled(anyLong(), anyLong(), anyInt())).thenAnswer(call -> stored.entrySet().stream()
                .filter(row -> row.getValue() == null && row.getKey() > call.<Long>getArgument(0)
                        && row.getKey() <= call.<Long>getArgument(1))
                .limit(call.<Integer>getArgument(2)).map(row -> new Unfilled(row.getKey(), row.getKey())).toList());
        when(replays.fillBroadcastEndedAt(anyLong(), any())).thenAnswer(call ->
                stored.replace(call.getArgument(0), null, call.getArgument(1)));
        when(broadcasts.findOverviews(anyCollection())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(0);
            asked.add(List.copyOf(ids));
            beforeAnswer.accept(ids);
            return ids.stream().filter(id -> !gone.contains(id))
                    .map(id -> new BroadcastOverview(id, "t", ENDED, ENDED)).toList();
        });
    }

    private void unfilled(long from, long to) {
        for (long id = from; id <= to; id++) {
            stored.put(id, null);
        }
    }

    @Test
    void asksNothingWhenNothingIsUnfilled() {
        stored.put(1L, ENDED);
        assertThat(service.runOnce()).isTrue();
        verify(broadcasts, never()).findOverviews(anyCollection());
    }

    @Test
    void fillsEveryRowAskingAtMostOneHundredAtATime() {
        unfilled(1, 250);

        assertThat(service.runOnce()).isTrue();

        assertThat(asked).extracting(List::size).containsExactly(100, 100, 50);
        assertThat(stored.values()).containsOnly(ENDED);
    }

    /** 앞 100개가 모두 삭제된 방송이어도 뒤를 채우고, 같은 행을 다시 묻지 않는다. */
    @Test
    void rowsThatCannotBeFilledDoNotBlockTheRestAndAreAskedOnce() {
        unfilled(1, 150);
        for (long id = 1; id <= 100; id++) {
            gone.add(id);
        }

        assertThat(service.runOnce()).as("채울 수 없는 행은 실패가 아니다").isTrue();

        assertThat(asked.stream().flatMap(List::stream)).doesNotHaveDuplicates().hasSize(150);
        assertThat(stored.get(100L)).isNull();
        assertThat(stored.get(101L)).isEqualTo(ENDED);
    }

    @Test
    void leavesABroadcastThatHasNotEnded() {
        unfilled(1, 1);
        when(broadcasts.findOverviews(anyCollection())).thenReturn(List.of(new BroadcastOverview(1, "t", ENDED, null)));

        assertThat(service.runOnce()).isTrue();
        verify(replays, never()).fillBroadcastEndedAt(anyLong(), any());
    }

    /** 도는 동안 새로 생긴 대상은 이번 회차가 보지 않는다. 계속 생겨도 회차가 끝난다. */
    @Test
    void fixesTheUpperBoundWhenTheRoundStarts() {
        unfilled(1, 100);
        beforeAnswer = ids -> unfilled(stored.size() + 1L, stored.size() + 100L);

        assertThat(service.runOnce()).isTrue();

        assertThat(asked).hasSize(1);
        assertThat(stored.get(100L)).isEqualTo(ENDED);
        assertThat(stored.get(101L)).isNull();
    }

    /** 한 묶음의 조회가 계속 실패해도 뒤 묶음은 채운다. 실패는 알려서 다음 회차에 다시 한다. */
    @Test
    void aFailedBatchDoesNotBlockTheNextAndIsReported() {
        unfilled(1, 200);
        beforeAnswer = ids -> {
            if (ids.contains(1L)) {
                throw new IllegalStateException("boom");
            }
        };

        assertThat(service.runOnce()).isFalse();
        assertThat(stored.get(1L)).isNull();
        assertThat(stored.get(200L)).isEqualTo(ENDED);

        beforeAnswer = ids -> { };
        assertThat(service.runOnce()).as("다시 실행하면 남은 것만 채운다").isTrue();
        assertThat(asked.get(asked.size() - 1)).hasSize(100).contains(1L);
        assertThat(stored.values()).containsOnly(ENDED);
    }

    @Test
    void aFailureToReadTheTargetsIsThrownToTheRunner() {
        when(replays.findMaxUnfilledId()).thenThrow(new IllegalStateException("db"));
        assertThatThrownBy(service::runOnce).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void stopsBetweenBatches() {
        unfilled(1, 300);
        beforeAnswer = ids -> service.stop();

        service.runOnce();

        assertThat(asked).hasSize(1);
        assertThat(stored.get(300L)).isNull();
    }
}
