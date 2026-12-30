package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 재생 URL 발급(RC-D082, RC-T030·RC-T032·RC-T033). */
class PlaybackServiceTest {

    private static final Instant ENDED = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant EXPIRY = ENDED.plus(Duration.ofDays(30));
    private static final String KEY = "recordings/k";

    /** 객체를 확인하는 동안 시간이 흐르게 한다. */
    private static final class MovingClock extends Clock {
        private Instant now;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MovingClock clock = new MovingClock();
    private final ReplayQueryService replays = mock(ReplayQueryService.class);
    private final PlaybackCheck check = mock(PlaybackCheck.class);
    private final PlaybackStorage storage = mock(PlaybackStorage.class);
    private final PlaybackService service = new PlaybackService(replays, check, storage, clock);

    @BeforeEach
    void visible() {
        clock.now = ENDED.plusSeconds(60);
        when(replays.getVisible(1)).thenReturn(new Replay(new ReplayRow(1, 10, 20, ENDED, 5000, null, KEY), "t", ENDED,
                "n"));
        when(storage.isConfigured()).thenReturn(true);
        when(check.exists(KEY)).thenReturn(true);
        when(storage.sign(anyString(), any())).thenAnswer(call ->
                new PlaybackUrl("https://signed", clock.now.plus(call.getArgument(1))));
    }

    private RecordingErrorCode refusal() {
        BusinessException ex = catchThrowableOfType(BusinessException.class, () -> service.issue(1));
        assertThat(ex).as("거부됐다").isNotNull();
        return (RecordingErrorCode) ex.errorCode();
    }

    @Test
    void signsForOneHour() {
        assertThat(service.issue(1).url()).isEqualTo("https://signed");
        verify(storage).sign(KEY, Duration.ofHours(1));
    }

    /** 남은 시간이 1시간보다 짧으면 만료를 넘지 않는다. 서명하는 동안 초가 바뀌는 것까지 1초를 남긴다. */
    @ParameterizedTest
    @CsvSource({"3600000, 3599", "3601000, 3600", "3601999, 3600", "10500, 9", "2000, 1"})
    void neverOutlivesTheRecording(long remainingMs, long expectedSeconds) {
        clock.now = EXPIRY.minusMillis(remainingMs);
        assertThat(service.issue(1).expiresAt()).isBeforeOrEqualTo(EXPIRY);
        verify(storage).sign(KEY, Duration.ofSeconds(expectedSeconds));
    }

    @Test
    void doesNotIssueWhenTheRecordingExpiredWhileChecking() {
        clock.now = EXPIRY.minusSeconds(2);
        when(check.exists(KEY)).thenAnswer(call -> {
            clock.now = EXPIRY;
            return true;
        });
        assertThat(refusal()).isEqualTo(RecordingErrorCode.NOT_FOUND);
        verify(storage, never()).sign(anyString(), any());
    }

    @Test
    void measuresTheRemainingTimeAfterTheCheck() {
        clock.now = EXPIRY.minusSeconds(100);
        when(check.exists(KEY)).thenAnswer(call -> {
            clock.now = EXPIRY.minusSeconds(97);
            return true;
        });
        service.issue(1);
        verify(storage).sign(KEY, Duration.ofSeconds(96));
    }

    @Test
    void anInvisibleRecordingNeverReachesTheStorage() {
        when(replays.getVisible(1)).thenThrow(RecordingErrorCode.NOT_FOUND.toException());
        assertThat(refusal()).isEqualTo(RecordingErrorCode.NOT_FOUND);
        verifyNoInteractions(check, storage);
    }

    @Test
    void aConfirmedAbsenceIsAMissingFile() {
        when(check.exists(KEY)).thenReturn(false);
        assertThat(refusal()).isEqualTo(RecordingErrorCode.FILE_NOT_FOUND);
        verify(storage, never()).sign(anyString(), any());
    }

    @Test
    void withoutSettingsItIsUnavailable() {
        when(storage.isConfigured()).thenReturn(false);
        assertThat(refusal()).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
        verifyNoInteractions(check);
    }

    @Test
    void aSigningFailureIsUnavailable() {
        doThrow(new IllegalStateException("x")).when(storage).sign(anyString(), any());
        assertThat(refusal()).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
    }

    /** 서명하는 동안 시간이 흘러 녹화가 만료됐으면 URL의 만료 시각이 어떻든 볼 수 없는 녹화다. */
    @ParameterizedTest
    @ValueSource(longs = {-1000, 0, 1000})
    void doesNotIssueWhenTheRecordingExpiredWhileSigning(long urlPastRecordingMs) {
        clock.now = EXPIRY.minusSeconds(10);
        signsAt(EXPIRY, EXPIRY.plusMillis(urlPastRecordingMs));
        assertThat(refusal()).isEqualTo(RecordingErrorCode.NOT_FOUND);
    }

    /** 남은 시간을 잰 뒤 서명이 늦어지면 URL이 녹화보다 오래 남는다. 녹화는 아직 볼 수 있으므로 다시 시도하게 한다. */
    @Test
    void aUrlThatOutlivesTheRecordingIsNotIssued() {
        clock.now = EXPIRY.minusSeconds(10);
        signsAt(EXPIRY.minusSeconds(5), EXPIRY.plusMillis(1));
        assertThat(refusal()).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    void aUrlThatIsAlreadyExpiredIsNotIssued(long urlRemainingMs) {
        Instant now = EXPIRY.minusSeconds(5);
        clock.now = EXPIRY.minusSeconds(10);
        signsAt(now, now.plusMillis(urlRemainingMs));
        assertThat(refusal()).isEqualTo(RecordingErrorCode.STORAGE_UNAVAILABLE);
    }

    @Test
    void aUrlMayEndExactlyWithTheRecording() {
        clock.now = EXPIRY.minusSeconds(10);
        signsAt(EXPIRY.minusMillis(1), EXPIRY);
        assertThat(service.issue(1).expiresAt()).isEqualTo(EXPIRY);
    }

    /** 서명이 끝난 시각과 서명된 URL의 만료 시각을 정한다. */
    private void signsAt(Instant finished, Instant urlExpiresAt) {
        doAnswer(call -> {
            clock.now = finished;
            return new PlaybackUrl("https://signed", urlExpiresAt);
        }).when(storage).sign(anyString(), any());
    }

    @Test
    void theUrlIsMaskedWhenPrinted() {
        assertThat(service.issue(1).toString()).doesNotContain("signed");
    }
}
