package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.recording.app.Admission;
import com.yhs.livestreaming.recording.app.PathListing;
import com.yhs.livestreaming.recording.app.PublishObservationStore;
import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.app.RecordingStore;
import com.yhs.livestreaming.recording.domain.PublishObservation;
import com.yhs.livestreaming.recording.domain.PublishObservation.ObservationEnd;
import com.yhs.livestreaming.recording.domain.PublishObservation.Reception;
import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 실제 PostgreSQL에서 송출 관찰의 저장(RC-T056). 저장소는 상태를 메모리에 두지 않아 재시작해도 이어진다. */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, RecordingRepositoryAdapter.class, PublishObservationRepositoryAdapter.class,
        RecordingStore.class, PublishObservationStore.class, PublishObservationPersistenceTest.Config.class})
@Testcontainers
class PublishObservationPersistenceTest {

    @TestConfiguration
    static class Config {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final String A = "0123456789abcdef0123456789abcdef";
    private static final String B = "fedcba9876543210fedcba9876543210";
    private static final Instant T0 = Instant.parse("2026-12-29T00:00:00Z");
    private static final Instant BOOT = T0.minusSeconds(3600);

    @Autowired
    private RecordingStore recordingStore;
    @Autowired
    private PublishObservationStore store;
    @Autowired
    private RecordingRepository recordings;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE recordings RESTART IDENTITY CASCADE");
    }

    private long recording(long broadcastId, String path) {
        recordingStore.register(new BroadcastStatusView(broadcastId, 20, BroadcastState.LIVE, null, path),
                Admission.allowed(), List.of());
        return recordings.findByBroadcastId(broadcastId).orElseThrow().getId();
    }

    private static Sighting sighting(String connection, long second, long bytes) {
        return new Sighting(connection, T0.minusSeconds(1), true, bytes, T0.plusSeconds(second));
    }

    private void observe(long second, Map<String, Sighting> publishing) {
        observe(second, publishing, Set.of());
    }

    private void observe(long second, Map<String, Sighting> publishing, Set<String> unknown) {
        store.record(new PathListing(T0.plusSeconds(second), BOOT, publishing, unknown, false));
    }

    @Test
    void updatesOneRowWhileNothingChangesAndKeepsStalls() {
        long id = recording(1, A);
        for (int i = 0; i < 20; i++) {
            observe(i * 10, Map.of(A, sighting("c1", i * 10, 100 + i)));
        }
        assertThat(store.findByRecording(id)).hasSize(1);
        observe(200, Map.of(A, sighting("c1", 200, 119)));
        observe(210, Map.of(A, sighting("c1", 210, 300)));

        assertThat(store.findByRecording(id)).extracting(PublishObservation::getReception)
                .containsExactly(Reception.RECEIVING, Reception.STALLED, Reception.RECEIVING);
    }

    @Test
    void absenceIsConfirmedOnlyForPathsTheListingCouldJudge() {
        long a = recording(1, A);
        long b = recording(2, B);
        observe(0, Map.of(A, sighting("c1", 0, 1), B, sighting("c2", 0, 1)));

        observe(10, Map.of(), Set.of(B));

        assertThat(store.findByRecording(a)).extracting(PublishObservation::getReception)
                .containsExactly(Reception.SINGLE, Reception.ABSENT);
        assertThat(store.findByRecording(a).get(0)).satisfies(row -> {
            assertThat(row.getEndReason()).isEqualTo(ObservationEnd.GONE);
            assertThat(row.getEndConfirmedAt()).isEqualTo(T0.plusSeconds(10));
        });
        assertThat(store.findByRecording(b)).singleElement().matches(PublishObservation::isOpen);
    }

    /** 수집은 끝났는데 중지 설정이 남은 녹화가 다른 방송의 관찰까지 막지 않는다. */
    @Test
    void aFinishedRecordingWithALeftoverStopDoesNotBlockTheOthers() {
        long finished = recording(1, A);
        long other = recording(2, B);
        observe(0, Map.of(B, sighting("c2", 0, 1)));
        jdbc.update("""
                UPDATE recordings SET ingest_finished_at = now(), stop_requested_at = now(), stop_reason = 'DURATION_LIMIT',
                    stop_requested_duration_ms = 1, stop_requested_bytes = 1, stop_applied_at = now(),
                    boundary_state = 'DETERMINED', boundary_order = 1 WHERE id = ?""", finished);

        observe(10, Map.of(B, sighting("c2", 10, 2)));

        assertThat(store.findByRecording(finished)).hasSize(1);
        assertThat(store.findByRecording(other)).singleElement()
                .matches(row -> row.getEndedAt().equals(T0.plusSeconds(10)));
    }

    /** 수집이 먼저 끝나도 연결이 사라진 것은 기록해야 종료를 판정할 수 있다. */
    @Test
    void confirmsTheEndEvenAfterIngestFinished() {
        long id = recording(1, A);
        observe(0, Map.of(A, sighting("c1", 0, 1)));
        jdbc.update("UPDATE recordings SET ingest_finished_at = now() WHERE id = ?", id);

        observe(10, Map.of());
        observe(20, Map.of());

        assertThat(store.findByRecording(id)).as("끝난 녹화의 송출 없음은 더 늘리지 않는다")
                .extracting(PublishObservation::getEndedAt).containsExactly(T0, T0.plusSeconds(10));
        assertThat(store.findByRecording(id).get(0).getEndReason()).isEqualTo(ObservationEnd.GONE);
    }

    @Test
    void aNewConnectionAfterTheEndStartsANewRow() {
        long id = recording(1, A);
        observe(0, Map.of(A, sighting("c1", 0, 1)));
        observe(10, Map.of());
        observe(20, Map.of());
        observe(30, Map.of(A, sighting("c2", 30, 1)));

        assertThat(store.findByRecording(id)).extracting(PublishObservation::getEndReason)
                .containsExactly(ObservationEnd.GONE, ObservationEnd.CONTINUED, null);
    }

    /** Backend가 늦게 떠서 연결을 한 번도 못 봤어도 송출이 끝난 것은 확인할 수 있어야 한다. */
    @Test
    void recordsAbsenceEvenIfNoConnectionWasSeen() {
        long id = recording(1, A);
        observe(0, Map.of(), Set.of(A));
        assertThat(store.findByRecording(id)).isEmpty();
        observe(10, Map.of());
        assertThat(store.findByRecording(id)).singleElement()
                .matches(row -> row.getReception() == Reception.ABSENT && row.isOpen());
    }

    @Test
    void ignoresPathsWithoutARecording() {
        observe(0, Map.of(A, sighting("c1", 0, 1)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recording_observations", Integer.class)).isZero();
    }

    @Test
    void databaseAllowsOneOpenRowPerRecording() {
        recording(1, A);
        observe(0, Map.of(A, sighting("c1", 0, 1)));
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO recording_observations (recording_id, connection_id, available_at, audio, reception,
                    started_at, ended_at, inbound_bytes)
                SELECT recording_id, 'x', available_at, audio, reception, started_at, ended_at, inbound_bytes
                FROM recording_observations""")).isInstanceOf(DataIntegrityViolationException.class);
    }
}
