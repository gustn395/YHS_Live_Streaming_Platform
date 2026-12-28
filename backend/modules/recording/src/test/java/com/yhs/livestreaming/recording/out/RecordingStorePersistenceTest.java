package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.recording.app.Admission;
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.app.RecordingStore;
import com.yhs.livestreaming.recording.app.RecordingStore.Usage;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 실제 PostgreSQL에서 녹화 저장의 왕복·동시성(RC-D026 (2)·RC-D027). RC-T003·RC-T004·RC-T012의 DB 몫이다. */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, RecordingRepositoryAdapter.class, RecordingStore.class,
        RecordingStorePersistenceTest.Config.class})
@Testcontainers
class RecordingStorePersistenceTest {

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

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final BroadcastStatusView BROADCAST =
            new BroadcastStatusView(10, 20, BroadcastState.LIVE, null, HEX);
    private static final Usage NOTHING = new Usage(0, 0);

    @Autowired
    private RecordingStore store;
    @Autowired
    private RecordingRepository recordings;
    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM recording_segments");
        jdbc.update("DELETE FROM recordings");
    }

    private static RecordingFile file(int second) {
        return RecordingFile.fromName(HEX, String.format("2026-12-27_09-00-%02d-000000_Z.mp4", second)).orElseThrow();
    }

    private static FolderListing listing(RecordingFile... files) {
        return FolderListing.of(Arrays.stream(files)
                .map(file -> new ObservedFile(file, 5, Instant.parse("2026-12-27T09:01:00Z"))).toList());
    }

    private Recording recording() {
        return recordings.findByBroadcastId(10).orElseThrow();
    }

    private void together(List<Runnable> works) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(works.size());
        try {
            CyclicBarrier barrier = new CyclicBarrier(works.size());
            List<Future<?>> results = new ArrayList<>();
            for (Runnable work : works) {
                results.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    work.run();
                    return null;
                }));
            }
            for (Future<?> result : results) {
                result.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejectedRecordingStaysUndeterminedUntilTheFolderIsRead() {
        store.register(BROADCAST, Admission.rejected(StopReason.DISK_UNKNOWN, false), List.of());
        assertThat(recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(recording().isAdmitted()).isFalse();

        store.resolveBoundary(recording().getId(), FolderListing.of(List.of()));
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    private long stoppedByCodec(RecordingFile... files) {
        store.register(BROADCAST, Admission.allowed(), List.of(files));
        long id = recording().getId();
        store.requestStop(id, StopReason.UNSUPPORTED_CODEC, listing(files), NOTHING);
        assertThat(recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        return id;
    }

    @Test
    void codecBoundaryExcludesOnlyTheFileOfThatConnection() {
        long id = stoppedByCodec(file(1), file(2));

        store.resolveCodecBoundary(id, listing(file(1), file(2)), file(2).relativePath(), file(2).startOrder());

        assertThat(recording().getBoundaryOrder()).isEqualTo(file(1).startOrder());
    }

    @Test
    void codecBoundaryIsNoneWhenOnlyThatConnectionWroteAFile() {
        long id = stoppedByCodec(file(1));

        store.resolveCodecBoundary(id, listing(file(1)), file(1).relativePath(), file(1).startOrder());

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
    }

    /** 경계 하나로 가를 수 없거나 증거가 부족하면 미확정이고, 일반 재판정으로도 풀리지 않는다. */
    @Test
    void codecBoundaryStaysUndeterminedWhenTheOrderIsMixedOrUnproven() {
        long id = stoppedByCodec(file(1), file(2), file(3));
        FolderListing all = listing(file(1), file(2), file(3));

        store.resolveCodecBoundary(id, all, file(2).relativePath(), file(2).startOrder()); // 뒤에 다른 파일이 있다
        store.resolveCodecBoundary(id, all, null, file(3).startOrder()); // 누가 썼는지 모르는 파일이 있다
        store.resolveCodecBoundary(id, all, file(1).relativePath(), file(2).startOrder()); // 연결보다 앞선 시각
        store.resolveCodecBoundary(id, FolderListing.unreadable(), file(3).relativePath(), file(3).startOrder());
        store.close(id, file(3).relativePath(), CloseEvidence.HOOK, Duration.ofSeconds(1),
                FileLookup.found(5, Instant.now()));
        store.resolveCodecBoundary(id, all, file(3).relativePath(), file(3).startOrder()); // 이미 닫힌 파일
        store.resolveBoundary(id, all);

        assertThat(recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
    }

    @Test
    void codecBoundaryDoesNotChangeADecidedOne() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1), file(2)));
        long id = recording().getId();
        store.requestStop(id, StopReason.DURATION_LIMIT, listing(file(1), file(2)), NOTHING);

        store.resolveCodecBoundary(id, listing(file(1), file(2)), file(2).relativePath(), file(2).startOrder());

        assertThat(recording().getBoundaryOrder()).isEqualTo(file(2).startOrder());
    }

    @Test
    void storesEveryValueOfARejectedRecording() {
        store.register(BROADCAST, Admission.rejected(StopReason.DISK_LOW, true), List.of(file(1)));

        Recording saved = recording();
        assertThat(saved.isAdmitted()).isFalse();
        assertThat(saved.getStatus()).isEqualTo(RecordingStatus.UNAVAILABLE);
        assertThat(saved.getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(saved.getStopRequestedAt()).isNotNull();
        assertThat(saved.getBoundaryState()).isEqualTo(BoundaryState.NONE);
        assertThat(saved.getOwnerId()).isEqualTo(20);
        assertThat(saved.getStreamPathId()).isEqualTo(HEX);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(recordings.findOpen()).extracting(Recording::getId).containsExactly(saved.getId());
    }

    @RepeatedTest(5)
    void concurrentHooksMakeOneRecordingAndOneSegmentPerFile() throws Exception {
        List<Runnable> works = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            int number = i;
            works.add(() -> store.register(BROADCAST, number % 2 == 0 ? Admission.allowed()
                    : Admission.rejected(StopReason.DISK_LOW, true),
                    List.of(file(number % 2 + 1))));
        }
        together(works);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM recordings", Long.class)).isEqualTo(1);
        assertThat(recordings.findSegments(recording().getId())).extracting(RecordingSegment::getStartOrder)
                .containsExactly(file(1).startOrder(), file(2).startOrder());
    }

    @RepeatedTest(5)
    void concurrentStopsKeepOneReasonAndOneBoundary() throws Exception {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        long id = recording().getId();
        together(List.of(
                () -> store.requestStop(id, StopReason.DURATION_LIMIT, listing(file(1)), new Usage(1, 1)),
                () -> store.requestStop(id, StopReason.UNSUPPORTED_CODEC, listing(file(1)), NOTHING),
                () -> store.register(BROADCAST, Admission.allowed(), List.of(file(2))),
                () -> store.close(id, file(1).relativePath(), CloseEvidence.HOOK, Duration.ofSeconds(1),
                        FileLookup.found(5, Instant.now()))));

        Recording saved = recording();
        if (saved.getStopReason() == StopReason.UNSUPPORTED_CODEC) {
            assertThat(saved.getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        } else {
            assertThat(saved.getStopReason()).isEqualTo(StopReason.DURATION_LIMIT);
            assertThat(saved.getBoundaryOrder()).isIn(file(1).startOrder(), file(2).startOrder());
        }
        assertThat(recordings.findSegments(id)).hasSize(2);
        assertThat(recordings.findSegments(id).get(0).isClosed()).isTrue();
    }

    @Test
    void closedValuesAndTheBoundarySurviveARoundTrip() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(2), file(1)));
        long id = recording().getId();
        store.close(id, file(1).relativePath(), CloseEvidence.HOOK, Duration.ofMillis(1500),
                FileLookup.found(77, Instant.parse("2026-12-27T09:00:03Z")));
        store.requestStop(id, StopReason.SIZE_LIMIT, listing(), new Usage(1500, 77));
        store.markStopApplied(id);

        RecordingSegment first = recordings.findSegments(id).get(0);
        assertThat(first.getDurationMs()).isEqualTo(1500);
        assertThat(first.getSizeBytes()).isEqualTo(77);
        assertThat(recording().getBoundaryOrder()).isEqualTo(file(2).startOrder());
        assertThat(recording().getStopRequestedBytes()).isEqualTo(77);
        assertThat(recording().getStopAppliedAt()).isNotNull();
    }

    @Test
    void undeterminedBoundaryIsResolvedOnlyWithoutNewerFiles() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        long id = recording().getId();
        store.requestStop(id, StopReason.DISK_UNKNOWN, FolderListing.unreadable(), NOTHING);

        store.resolveBoundary(id, listing(file(1), file(2)));
        assertThat(recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(recordings.findSegments(id)).hasSize(2);
    }

    /** 시계가 뒤로 가면 중지 뒤에 시작한 파일의 시각이 더 이를 수 있다. 등록되지 않았던 파일이 있으면 확정하지 않는다. */
    @Test
    void anUnknownFileWithAnEarlierNameKeepsTheBoundaryUndetermined() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(2)));
        long id = recording().getId();
        store.requestStop(id, StopReason.DISK_UNKNOWN, FolderListing.unreadable(), NOTHING);

        store.resolveBoundary(id, listing(file(1), file(2)));

        assertThat(recording().getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
    }

    @Test
    void staleFolderListingDoesNotReopenANewlyClosedSegment() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        long id = recording().getId();
        Instant observedAt = Instant.now();
        FolderListing stale = listing(file(1));
        store.close(id, file(1).relativePath(), CloseEvidence.HOOK, Duration.ofSeconds(9),
                FileLookup.found(99, Instant.parse("2026-12-27T09:02:00Z")));

        store.finishIngest(id, stale, observedAt);

        assertThat(recordings.findSegments(id).get(0).isClosed()).isTrue();
        assertThat(recording().getIngestFinishedAt()).as("옛 목록으로는 끝내지 않는다").isNull();
    }

    @Test
    void finishedRecordingLeavesTheOpenListUntilALateFileAppears() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        long id = recording().getId();
        store.close(id, file(1).relativePath(), CloseEvidence.HOOK, Duration.ofSeconds(9),
                FileLookup.found(5, Instant.parse("2026-12-27T09:01:00Z")));
        assertThat(store.finishIngest(id, listing(file(1)), Instant.now())).isTrue();
        assertThat(recording().getIngestFinishedAt()).isNotNull();
        assertThat(recordings.findOpen()).isEmpty();

        store.register(BROADCAST, Admission.allowed(), List.of(file(2)));
        assertThat(recordings.findOpen()).hasSize(1);
    }
}
