package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.recording.app.OwnerRecording.HoldCode;
import com.yhs.livestreaming.recording.app.OwnerRecording.Status;
import com.yhs.livestreaming.recording.app.OwnerRecording.StopCode;
import com.yhs.livestreaming.recording.domain.Boundary;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/** 소유자 상태 조회(RC-D083, RC-T010·RC-T031). */
class OwnerRecordingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    private static final Duration RETENTION = Duration.ofDays(30);

    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final RecordingRepository recordings = mock(RecordingRepository.class);
    private final OwnerRecordingService service =
            new OwnerRecordingService(broadcasts, recordings, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void owned() {
        when(broadcasts.findStatus(10)).thenReturn(Optional.of(new BroadcastStatusView(10, 20, BroadcastState.ENDED,
                null, "0".repeat(32))));
    }

    private static Recording recording() {
        Recording recording = Recording.start(10, 20, "0".repeat(32));
        ReflectionTestUtils.setField(recording, "id", 1L);
        return recording;
    }

    private static Recording processing() {
        Recording recording = recording();
        recording.finishIngest(NOW);
        recording.startProcessing("t", NOW);
        return recording;
    }

    private static Recording published(Instant endedAt) {
        Recording recording = processing();
        recording.completeProcessing("t");
        recording.publish("t", endedAt, NOW);
        return recording;
    }

    private OwnerRecording read(Recording recording) {
        when(recordings.findByBroadcastId(10)).thenReturn(Optional.of(recording));
        return service.get(10, 20);
    }

    @Test
    void showsTheCollectionAndTheProcessingSeparately() {
        assertThat(read(recording())).isEqualTo(new OwnerRecording(1, 10, Status.RECORDING, null, null, null));
        Recording collected = recording();
        collected.finishIngest(NOW);
        assertThat(read(collected).status()).isEqualTo(Status.PROCESSING);
        assertThat(read(processing()).status()).isEqualTo(Status.PROCESSING);
        Recording processed = processing();
        processed.completeProcessing("t");
        assertThat(read(processed).status()).isEqualTo(Status.PROCESSING);
    }

    @Test
    void showsAPublicationUntilItExpires() {
        Instant almost = NOW.minus(RETENTION).plusNanos(1000);
        assertThat(read(published(almost))).extracting(OwnerRecording::status, OwnerRecording::expiresAt)
                .containsExactly(Status.PUBLISHED, almost.plus(RETENTION));
        assertThat(read(published(NOW.minus(RETENTION)))).extracting(OwnerRecording::status, OwnerRecording::expiresAt)
                .containsExactly(Status.EXPIRED, NOW);
    }

    /** 채우기 전에는 공개 조회에 나오지 않으므로 공개됐다고 알리지 않는다. */
    @Test
    void aPublicationWithoutAnEndTimeIsStillProcessing() {
        assertThat(read(published(null))).extracting(OwnerRecording::status, OwnerRecording::expiresAt)
                .containsExactly(Status.PROCESSING, null);
    }

    @ParameterizedTest
    @EnumSource(HoldReason.class)
    void showsTheReasonForWithholding(HoldReason reason) {
        Recording recording = processing();
        recording.withhold("t", reason);
        assertThat(read(recording)).extracting(OwnerRecording::status, OwnerRecording::holdReason)
                .containsExactly(Status.WITHHELD, HoldCode.valueOf(reason.name()));
    }

    /** 공개를 내린 녹화에는 방송 종료 시각이 남아 있지만, 만료 시각은 공개 중이거나 만료된 녹화에만 있다. */
    @Test
    void aWithdrawnPublicationHasNoExpiry() {
        Recording recording = published(NOW);
        recording.withdraw("t", NOW);
        assertThat(read(recording)).isEqualTo(new OwnerRecording(1, 10, Status.WITHHELD, null, HoldCode.LOST, null));
    }

    @ParameterizedTest
    @EnumSource(StopReason.class)
    void showsTheReasonForStopping(StopReason reason) {
        Recording recording = recording();
        recording.requestStop(reason, Boundary.none(), 0, 0, NOW);
        assertThat(read(recording)).extracting(OwnerRecording::status, OwnerRecording::stopReason)
                .containsExactly(Status.UNAVAILABLE, StopCode.valueOf(reason.name()));
    }

    /** 실패한 단계와 걸린 시간은 어디에도 없다. */
    @Test
    void showsOnlyThatTheProcessingFailed() {
        Recording recording = processing();
        recording.failProcessing("t", ProcessStage.MERGE, 5, NOW);
        assertThat(read(recording)).isEqualTo(new OwnerRecording(1, 10, Status.FAILED, null, null, null));
    }

    /** 물리 정리가 어디까지 됐는지는 보이지 않는다(RC-D075). */
    @Test
    void aDeletedRecordingShowsOnlyThatItWasDeleted() {
        Recording expired = published(NOW.minus(RETENTION));
        expired.delete(NOW);
        OwnerRecording deleted = new OwnerRecording(1, 10, Status.DELETED, null, null, null);
        assertThat(read(expired)).isEqualTo(deleted);
        expired.localPurgeFailed(NOW);
        assertThat(read(expired)).isEqualTo(deleted);
        expired.markLocalPurged(NOW);
        expired.markPurged(NOW);
        assertThat(read(expired)).isEqualTo(deleted);

        Recording withheld = processing();
        withheld.withhold("t", HoldReason.LOST);
        withheld.delete(NOW);
        assertThat(read(withheld)).isEqualTo(deleted);
        Recording open = recording();
        open.delete(NOW);
        assertThat(read(open)).isEqualTo(deleted);
    }

    @Test
    void refusesOthersBeforeReadingTheRecording() {
        BusinessException other = catchThrowableOfType(BusinessException.class, () -> service.get(10, 21));
        assertThat(other.errorCode()).isEqualTo(CommonErrorCode.ACCESS_DENIED);

        when(broadcasts.findStatus(11)).thenReturn(Optional.empty());
        BusinessException missing = catchThrowableOfType(BusinessException.class, () -> service.get(11, 21));
        assertThat(missing.errorCode()).isEqualTo(RecordingErrorCode.BROADCAST_NOT_FOUND);
        verifyNoInteractions(recordings);
    }

    @Test
    void tellsTheOwnerThatThereIsNoRecording() {
        when(recordings.findByBroadcastId(10)).thenReturn(Optional.empty());
        assertThat(catchThrowableOfType(BusinessException.class, () -> service.get(10, 20)).errorCode())
                .isEqualTo(RecordingErrorCode.NOT_FOUND);
    }
}
