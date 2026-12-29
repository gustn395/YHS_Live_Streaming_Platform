package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.any;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class PublishObservationServiceTest {

    private static final PathListing LISTING = new PathListing(Instant.EPOCH, Instant.EPOCH, Map.of(), Set.of(), false);

    private final RecordingMediaControl media = mock(RecordingMediaControl.class);
    private final PublishObservationStore store = mock(PublishObservationStore.class);
    private final RecordingActivity activity = mock(RecordingActivity.class);
    private final PublishObservationService service = new PublishObservationService(media, store, activity);

    /** 불완전한 목록으로 송출 없음을 기록하지 않는다. */
    @Test
    void recordsOnlyCompleteListings() {
        given(media.listPaths()).willReturn(Optional.empty());
        service.observe();
        verify(store, never()).record(any());

        given(media.listPaths()).willReturn(Optional.of(LISTING));
        service.observe();
        verify(store, times(1)).record(LISTING);
        verify(activity, times(1)).update(LISTING);
    }

    @Test
    void aFailedListingMakesTheRecordingStateUnknown() {
        given(media.listPaths()).willReturn(Optional.empty());
        service.observe();
        verify(activity).unknown();
    }

    @Test
    void logsOnlyChanges(CapturedOutput output) {
        given(media.listPaths()).willReturn(Optional.empty());
        service.observe();
        service.observe();
        given(media.listPaths()).willReturn(Optional.of(LISTING));
        service.observe();
        service.observe();
        assertThat(output.getAll().split("송출 목록을 읽지 못했다", -1)).hasSize(2);
        assertThat(output.getAll().split("송출 목록을 다시 읽는다", -1)).hasSize(2);
    }
}
