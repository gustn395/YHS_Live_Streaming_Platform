package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.recording.domain.Recording;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;

/** 소유자의 단독 삭제와 방송 삭제 이벤트의 확인(RC-T034·RC-T086). */
class RecordingDeletionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    private static final String PATH = "0".repeat(32);

    private final RecordingRepository recordings = mock(RecordingRepository.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final BroadcastInfoQueryApi info = mock(BroadcastInfoQueryApi.class);
    private final ReplayQueryService replays = mock(ReplayQueryService.class);
    private final PurgeStore purges = mock(PurgeStore.class);
    private final UploadService uploads = mock(UploadService.class);
    private final RecordingDeletionService service =
            new RecordingDeletionService(recordings, broadcasts, info, replays, purges, uploads);
    private final Recording recording = Recording.start(10, 20, PATH);

    @BeforeEach
    void setUp() {
        when(recordings.findById(1)).thenReturn(Optional.of(recording));
        broadcast(BroadcastState.ENDED);
        when(purges.delete(1)).thenReturn(true);
    }

    private void broadcast(BroadcastState state) {
        when(broadcasts.findStatus(10)).thenReturn(Optional.of(new BroadcastStatusView(10, 20, state, null, PATH)));
    }

    private void refused(long memberId, Object code) {
        BusinessException refused = catchThrowableOfType(BusinessException.class, () -> service.delete(1, memberId));
        assertThat(refused.errorCode()).isEqualTo(code);
        verify(purges, never()).delete(anyLong());
        verify(uploads, never()).cancel(anyLong());
    }

    @Test
    void theOwnerDeletesAndTheRunningUploadStopsAfterwards() {
        service.delete(1, 20);
        InOrder order = inOrder(purges, uploads);
        order.verify(purges).delete(1);
        order.verify(uploads).cancel(1);
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = "ENDED", mode = EnumSource.Mode.EXCLUDE)
    void refusesUntilTheBroadcastEnds(BroadcastState state) {
        broadcast(state);
        refused(20, RecordingErrorCode.DELETE_NOT_ALLOWED);
    }

    @Test
    void aMissingRecordingOrBroadcastIsNotFound() {
        when(broadcasts.findStatus(10)).thenReturn(Optional.empty());
        refused(20, RecordingErrorCode.NOT_FOUND);
        when(recordings.findById(1)).thenReturn(Optional.empty());
        refused(20, RecordingErrorCode.NOT_FOUND);
    }

    /** 볼 수 있는 녹화만 403이다. 볼 수 없으면 있는지도 알리지 않는다. 방송 상태도 드러나지 않는다. */
    @Test
    void othersAreForbiddenOnlyWhenTheyCanSeeIt() {
        broadcast(BroadcastState.LIVE);
        refused(21, CommonErrorCode.ACCESS_DENIED);
        when(replays.getVisible(1)).thenThrow(RecordingErrorCode.NOT_FOUND.toException());
        refused(21, RecordingErrorCode.NOT_FOUND);
    }

    @Test
    void deletingTwiceIsNotFound() {
        when(purges.delete(1)).thenReturn(false);
        BusinessException refused = catchThrowableOfType(BusinessException.class, () -> service.delete(1, 20));
        assertThat(refused.errorCode()).isEqualTo(RecordingErrorCode.NOT_FOUND);
    }

    // ---- 방송 삭제 이벤트 ----

    @Test
    void deletesAfterConfirmingTheEventOnce() {
        when(purges.deleteOfBroadcast(10)).thenReturn(Optional.of(1L));
        service.request(10);
        verify(purges, never()).deleteOfBroadcast(anyLong());
        service.processRequested();
        service.processRequested();
        verify(purges, times(1)).deleteOfBroadcast(10);
        verify(uploads).cancel(1);
    }

    @Test
    void aBroadcastThatStillExistsIsLeftAlone() {
        when(info.findOverview(10)).thenReturn(Optional.of(new BroadcastOverview(10, "t", NOW, NOW)));
        service.request(10);
        service.processRequested();
        verify(purges, never()).deleteOfBroadcast(anyLong());
    }

    /** 조회 실패는 삭제 근거가 아니다. 다음에 다시 확인하고, 다른 방송은 막지 않는다. */
    @Test
    void aFailedLookupIsAskedAgain() {
        when(info.findOverview(10)).thenThrow(new DataAccessResourceFailureException("test"))
                .thenReturn(Optional.empty());
        service.request(10);
        service.request(11);
        service.processRequested();
        verify(purges, never()).deleteOfBroadcast(10);
        verify(purges).deleteOfBroadcast(11);
        service.processRequested();
        verify(purges).deleteOfBroadcast(10);
    }
}
