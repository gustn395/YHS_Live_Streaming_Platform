package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.annotation.Transactional;

/** 시청자 수 상태별 응답(ST-T052, ST-D047). 방송 상태는 요청마다 한 번 읽은 값을 캐시보다 우선한다. */
class ViewerCountServiceTest {

    private static final long BROADCAST = 10L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";

    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final MediaViewerCounter counter = mock(MediaViewerCounter.class);
    private final ViewerCountCache cache = new ViewerCountCache(new ViewerCountProperties(null, null, null),
            Clock.fixed(Instant.parse("2026-12-12T12:00:00Z"), ZoneOffset.UTC));
    private final ViewerCountService service = new ViewerCountService(broadcasts, counter, cache);

    private void broadcastIs(BroadcastState state) {
        when(broadcasts.findStatus(BROADCAST)).thenReturn(Optional.of(
                new BroadcastStatusView(BROADCAST, 20L, state, null, PATH_ID)));
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"LIVE", "INTERRUPTED"})
    void viewableBroadcastIsCountedFromMediaServer(BroadcastState state) {
        broadcastIs(state);
        when(counter.countViewers(PATH_ID)).thenReturn(OptionalInt.of(3));

        assertThat(service.count(BROADCAST)).isEqualTo(new ViewerCount(BROADCAST, 3));
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"READY", "ENDED"})
    void notViewableBroadcastIsZeroWithoutAskingMediaServer(BroadcastState state) {
        broadcastIs(state);

        assertThat(service.count(BROADCAST)).isEqualTo(new ViewerCount(BROADCAST, 0));
        verifyNoInteractions(counter);
    }

    @Test
    void unknownCountIsNull() {
        broadcastIs(BroadcastState.LIVE);
        when(counter.countViewers(PATH_ID)).thenReturn(OptionalInt.empty());

        assertThat(service.count(BROADCAST)).isEqualTo(new ViewerCount(BROADCAST, null));
    }

    @Test
    void missingBroadcastIsNotFound() {
        when(broadcasts.findStatus(BROADCAST)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.count(BROADCAST)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(StreamingErrorCode.BROADCAST_NOT_FOUND));
        verifyNoInteractions(counter);
    }

    @Test
    void currentStateWinsOverCachedCount() {
        broadcastIs(BroadcastState.LIVE);
        when(counter.countViewers(PATH_ID)).thenReturn(OptionalInt.of(3));
        assertThat(service.count(BROADCAST).viewerCount()).isEqualTo(3);

        broadcastIs(BroadcastState.ENDED);
        assertThat(service.count(BROADCAST).viewerCount()).isZero();
        verify(counter, times(1)).countViewers(PATH_ID);
    }

    @Test
    void countingRunsOutsideTransaction() {
        assertThat(ViewerCountService.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(Arrays.stream(ViewerCountService.class.getDeclaredMethods())
                .noneMatch(method -> method.isAnnotationPresent(Transactional.class))).isTrue();
    }
}
