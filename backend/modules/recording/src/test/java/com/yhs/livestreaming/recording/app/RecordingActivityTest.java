package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import com.yhs.livestreaming.recording.domain.Recording;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 진행 중 녹화가 없다는 판정(RC-D046 (2)). 확실하지 않으면 녹화 중으로 본다. */
class RecordingActivityTest {

    private static final String A = "0123456789abcdef0123456789abcdef";
    private static final String B = "fedcba9876543210fedcba9876543210";

    private final RecordingMediaControl media = mock(RecordingMediaControl.class);
    private final RecordingRepository recordings = mock(RecordingRepository.class);
    private long now;
    private final RecordingActivity activity = new RecordingActivity(media, recordings, () -> now);

    private static PathListing listing(Set<String> unknown, boolean foreign, String... publishing) {
        Map<String, Sighting> sightings = new HashMap<>();
        for (String path : publishing) {
            sightings.put(path, new Sighting("c", Instant.EPOCH, true, 1, Instant.EPOCH));
        }
        return new PathListing(Instant.EPOCH, Instant.EPOCH, sightings, unknown, foreign);
    }

    private static Recording recording(String path, boolean applied) {
        Recording recording = mock(Recording.class);
        given(recording.getStreamPathId()).willReturn(path);
        given(recording.getStopAppliedAt()).willReturn(applied ? Instant.EPOCH : null);
        return recording;
    }

    @Test
    void idleOnlyWhileAFreshListingShowsNothing() {
        assertThat(activity.isIdle()).as("아직 모른다").isFalse();
        activity.update(listing(Set.of(), false), now);
        now += Duration.ofSeconds(30).toNanos();
        assertThat(activity.isIdle()).isTrue();
        now += 1;
        assertThat(activity.isIdle()).as("오래된 판정").isFalse();
    }

    @Test
    void aFailedListingIsActive() {
        activity.update(listing(Set.of(), false), now);
        activity.unknown();
        assertThat(activity.isIdle()).isFalse();
    }

    @Test
    void unknownOrForeignPathsAreActive() {
        activity.update(listing(Set.of(A), false), now);
        assertThat(activity.isIdle()).isFalse();
        activity.update(listing(Set.of(), true), now);
        assertThat(activity.isIdle()).isFalse();
    }

    @Test
    void aPublishingPathIsIdleOnlyWhenTheDatabaseAndTheConfigAgree() {
        List<Recording> open = List.of(recording(A, true), recording(B, false));
        given(recordings.findOpen()).willReturn(open);

        activity.update(listing(Set.of(), false, A), now);
        assertThat(activity.isIdle()).as("설정이 없다").isFalse();

        given(media.hasStop(any())).willReturn(true);
        activity.update(listing(Set.of(), false, A), now);
        assertThat(activity.isIdle()).isTrue();

        activity.update(listing(Set.of(), false, A, B), now);
        assertThat(activity.isIdle()).as("B는 멈춘 적이 없다").isFalse();
    }

    /** 정상 녹화 중에는 Control API를 더 부르지 않는다. */
    @Test
    void doesNotAskWhenSomethingIsClearlyRecording() {
        activity.update(listing(Set.of(), false, A), now);
        verify(media, never()).hasStop(any());
        assertThat(activity.isIdle()).isFalse();
    }
}
