package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * 공개 재생 정보(ST-T013, ST-D031)와 송출 상태(ST-T014, ST-D032) 조회. 저장소는 Mockito로 대신한다(포트를 직접 구현하면 병렬 작업의 포트
 * 변경에 컴파일이 깨진다).
 */
class StreamPlaybackServiceTest {

    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final PublishProperties PROPERTIES = new PublishProperties("auth-secret-0123456789abcdefghijk",
            "api-secret-0123456789abcdefghijklm", null, null, null);

    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final StreamSessionRepository sessions = mock(StreamSessionRepository.class);
    private final StreamPlaybackService service = new StreamPlaybackService(broadcasts, sessions, PROPERTIES);

    // ---- 재생 정보 (ST-T013) ----

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"LIVE", "INTERRUPTED"})
    void viewableBroadcastHasPlaybackUrl(BroadcastState state) {
        broadcastIs(state);

        assertThat(service.playback(BROADCAST)).isEqualTo(new StreamPlayback(BROADCAST, state,
                "https://localhost:8443/live/" + PATH_ID + "/whep"));
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"READY", "ENDED"})
    void notViewableBroadcastHasNoPlaybackUrl(BroadcastState state) {
        broadcastIs(state);

        assertThat(service.playback(BROADCAST)).isEqualTo(new StreamPlayback(BROADCAST, state, null));
    }

    @Test
    void playbackDoesNotReadSessions() {
        broadcastIs(BroadcastState.LIVE);

        service.playback(BROADCAST);

        verifyNoInteractions(sessions);
    }

    @Test
    void playbackOfMissingBroadcastIsNotFound() {
        when(broadcasts.findStatus(BROADCAST)).thenReturn(Optional.empty());

        assertNotFound(() -> service.playback(BROADCAST));
    }

    // ---- 송출 상태 (ST-T014) ----

    @ParameterizedTest
    @CsvSource({"PREPARING, false", "CONNECTING, false", "ACTIVE, true", "STOPPING, false"})
    void publishIsConfirmedOnlyWhenValidSessionIsActive(StreamSessionStatus sessionStatus, boolean confirmed) {
        broadcastIs(BroadcastState.LIVE);
        validSessionIs(sessionStatus);

        assertThat(service.status(BROADCAST)).isEqualTo(new StreamStatus(BROADCAST, BroadcastState.LIVE, confirmed));
    }

    @ParameterizedTest
    @EnumSource(BroadcastState.class)
    void withoutValidSessionPublishIsNotConfirmed(BroadcastState state) {
        broadcastIs(state);
        when(sessions.findValidByBroadcastId(BROADCAST)).thenReturn(Optional.empty());

        assertThat(service.status(BROADCAST)).isEqualTo(new StreamStatus(BROADCAST, state, false));
    }

    @ParameterizedTest
    @EnumSource(BroadcastState.class)
    void activeSessionIsReportedAsIsWhateverTheBroadcastState(BroadcastState state) { // 불일치도 그대로(ST-D032)
        broadcastIs(state);
        validSessionIs(StreamSessionStatus.ACTIVE);

        assertThat(service.status(BROADCAST)).isEqualTo(new StreamStatus(BROADCAST, state, true));
    }

    @Test
    void statusOfMissingBroadcastIsNotFound() {
        when(broadcasts.findStatus(BROADCAST)).thenReturn(Optional.empty());

        assertNotFound(() -> service.status(BROADCAST));
    }

    // ---- 조회 장애 ----

    @Test
    void sessionLookupFailureIsNotReportedAsNotConfirmed() {
        broadcastIs(BroadcastState.LIVE);
        when(sessions.findValidByBroadcastId(BROADCAST)).thenThrow(new DataAccessResourceFailureException("down"));

        assertThatThrownBy(() -> service.status(BROADCAST)).isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void broadcastLookupFailureIsNotReportedAsNotFound() {
        when(broadcasts.findStatus(BROADCAST)).thenThrow(new DataAccessResourceFailureException("down"));

        assertThatThrownBy(() -> service.playback(BROADCAST)).isInstanceOf(DataAccessResourceFailureException.class);
    }

    private void broadcastIs(BroadcastState state) {
        when(broadcasts.findStatus(BROADCAST))
                .thenReturn(Optional.of(new BroadcastStatusView(BROADCAST, OWNER, state, null, PATH_ID)));
    }

    private void validSessionIs(StreamSessionStatus status) {
        StreamSession session = StreamSession.prepare(UUID.randomUUID(), BROADCAST, OWNER, "a".repeat(64),
                NOW.plusSeconds(300));
        if (status != StreamSessionStatus.PREPARING) {
            session.markConnecting(UUID.randomUUID().toString());
        }
        if (status == StreamSessionStatus.ACTIVE || status == StreamSessionStatus.STOPPING) {
            session.markActive(NOW);
        }
        if (status == StreamSessionStatus.STOPPING) {
            session.requestStop();
        }
        assertThat(session.getStatus()).isEqualTo(status);
        when(sessions.findValidByBroadcastId(BROADCAST)).thenReturn(Optional.of(session));
    }

    private static void assertNotFound(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(StreamingErrorCode.BROADCAST_NOT_FOUND));
    }
}
