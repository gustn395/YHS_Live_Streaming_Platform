package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;

import java.time.Duration;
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
        verify(activity, times(1)).update(eq(LISTING), anyLong());
    }

    @Test
    void aFailedListingMakesTheRecordingStateUnknown() {
        given(media.listPaths()).willReturn(Optional.empty());
        service.observe();
        verify(activity).unknown();
    }

    /** 목록을 요청한 때부터 센다. 조회와 저장과 판정이 오래 걸렸으면 그만큼 오래된 사실이다(RC-D046 (2)). */
    @Test
    void theAgeOfAListingCountsFromTheRequest() {
        long[] now = {0};
        RecordingActivity real = new RecordingActivity(media, mock(RecordingRepository.class), () -> now[0]);
        PublishObservationService slow = new PublishObservationService(media, store, real, () -> now[0]);
        long[] delays = {10, 20};
        given(media.listPaths()).willAnswer(call -> {
            now[0] += Duration.ofSeconds(delays[0]).toNanos();
            return Optional.of(LISTING);
        });
        willAnswer(call -> now[0] += Duration.ofSeconds(delays[1]).toNanos()).given(store).record(any());

        slow.observe();
        assertThat(real.isIdle()).as("합쳐서 정확히 30초").isTrue();
        now[0]++;
        assertThat(real.isIdle()).isFalse();

        delays[1] = 21;
        slow.observe();
        assertThat(real.isIdle()).as("판정이 끝났을 때 이미 31초 지났다").isFalse();
    }

    /** 새 조회가 실패하면 앞 회차의 판정도 쓰지 않는다. */
    @Test
    void aFailedListingDiscardsTheEarlierJudgement() {
        RecordingActivity real = new RecordingActivity(media, mock(RecordingRepository.class), () -> 0);
        PublishObservationService service = new PublishObservationService(media, store, real, () -> 0);
        given(media.listPaths()).willReturn(Optional.of(LISTING), Optional.empty());
        service.observe();
        assertThat(real.isIdle()).isTrue();
        service.observe();
        assertThat(real.isIdle()).isFalse();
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
