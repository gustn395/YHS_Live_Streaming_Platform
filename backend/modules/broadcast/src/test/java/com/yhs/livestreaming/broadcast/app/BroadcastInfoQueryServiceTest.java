package com.yhs.livestreaming.broadcast.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * BC-T082·BC-T083의 DB 없이 확인할 수 있는 입력 규칙: 개수 상한, 빈 입력, 중복, 시각 정규화, 예외 전파(BC-D081·BC-D082).
 * 조회 결과 자체는 {@code BroadcastInfoRepositoryAdapterTest}가 실제 PostgreSQL로 확인한다.
 */
class BroadcastInfoQueryServiceTest {

    private static final Instant BEFORE = Instant.parse("2026-12-02T00:00:00Z");

    private final RecordingRepository repository = new RecordingRepository();
    private final BroadcastInfoQueryService service = new BroadcastInfoQueryService(repository);

    @Test
    void 빈_입력은_저장소를_부르지_않고_빈_목록이다() {
        assertThat(service.findOverviews(List.of())).isEmpty();
        assertThat(repository.overviewCalls).isEmpty();
    }

    @Test
    void 중복을_포함해_100개까지_받고_저장소에는_중복_없이_한_번만_넘긴다() {
        service.findOverviews(Collections.nCopies(100, 7L));

        assertThat(repository.overviewCalls).hasSize(1);
        assertThat(repository.overviewCalls.get(0)).containsExactly(7L);
    }

    @Test
    void 중복을_포함해_101개면_저장소를_부르지_않고_거부한다() {
        assertThatThrownBy(() -> service.findOverviews(Collections.nCopies(101, 7L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("101");
        assertThatThrownBy(() -> service.findOverviews(LongStream.rangeClosed(1, 101).boxed().toList()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.overviewCalls).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 101})
    void 시작한_방송의_개수가_1에서_100을_벗어나면_저장소를_부르지_않고_거부한다(int limit) {
        assertThatThrownBy(() -> service.findStartedBroadcasts(Instant.EPOCH, 0, BEFORE, limit))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(String.valueOf(limit));
        assertThat(repository.startedCalls).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void 시작한_방송의_개수는_1과_100을_허용한다(int limit) {
        service.findStartedBroadcasts(Instant.EPOCH, 0, BEFORE, limit);

        assertThat(repository.startedCalls).containsExactly(new StartedCall(Instant.EPOCH, 0, BEFORE, limit));
    }

    @Test
    void 커서_시각과_상한은_반올림하지_않고_마이크로초_미만을_버린다() {
        service.findStartedBroadcasts(Instant.parse("2026-12-01T00:00:00.000001999Z"), 3,
                Instant.parse("2026-12-01T00:00:00.000005500Z"), 10);

        assertThat(repository.startedCalls).containsExactly(new StartedCall(
                Instant.parse("2026-12-01T00:00:00.000001Z"), 3, Instant.parse("2026-12-01T00:00:00.000005Z"), 10));
    }

    @Test
    void 저장소_예외는_빈_결과로_바뀌지_않고_그대로_전파된다() {
        repository.failure = new IllegalStateException("DB 조회 실패");

        assertThatThrownBy(() -> service.findOverview(1)).isSameAs(repository.failure);
        assertThatThrownBy(() -> service.findOverviews(List.of(1L))).isSameAs(repository.failure);
        assertThatThrownBy(() -> service.findStartedBroadcasts(Instant.EPOCH, 0, BEFORE, 1)).isSameAs(repository.failure);
    }

    private record StartedCall(Instant after, long afterId, Instant before, int limit) {
    }

    /** 서비스가 저장소에 넘긴 값을 기록하는 대역. {@code failure}가 있으면 던진다. */
    private static final class RecordingRepository implements BroadcastInfoRepository {

        private final List<Collection<Long>> overviewCalls = new ArrayList<>();
        private final List<StartedCall> startedCalls = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public List<BroadcastOverview> findOverviews(Collection<Long> broadcastIds) {
            throwIfFailing();
            overviewCalls.add(broadcastIds);
            return List.of();
        }

        @Override
        public List<StartedBroadcast> findStarted(Instant afterStartedAt, long afterBroadcastId, Instant startedBefore,
                                                  int limit) {
            throwIfFailing();
            startedCalls.add(new StartedCall(afterStartedAt, afterBroadcastId, startedBefore, limit));
            return List.of();
        }

        private void throwIfFailing() {
            if (failure != null) {
                throw failure;
            }
        }
    }
}
