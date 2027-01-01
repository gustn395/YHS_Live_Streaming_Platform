package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.recording.app.Admission;
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FakeMembers;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.LateFile;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.PostprocessStore;
import com.yhs.livestreaming.recording.app.ProcessJob;
import com.yhs.livestreaming.recording.app.ProcessOutcome;
import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.app.RecordingStore;
import com.yhs.livestreaming.recording.app.RecordingStore.Usage;
import com.yhs.livestreaming.recording.app.ReplayEligibility;
import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.app.UploadStore;
import com.yhs.livestreaming.recording.app.UploadStore.Publication;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.FileScan;
import com.yhs.livestreaming.recording.domain.Overrun;
import com.yhs.livestreaming.recording.domain.ScannedFile;
import com.yhs.livestreaming.recording.domain.TrackScan;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.RecordingResult.Measures;
import com.yhs.livestreaming.recording.domain.RecordingResult.ResultFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 실제 PostgreSQL에서 공개 전환, 늦은 파일과의 경합, 정리 대상, 전체 용량(RC-T007·RC-T021·RC-T022·RC-T064·RC-T065). */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, RecordingRepositoryAdapter.class, PostprocessRepositoryAdapter.class,
        UploadRepositoryAdapter.class, RecordingStore.class, PostprocessStore.class, UploadStore.class,
        ReplayEligibility.class, UploadStorePersistenceTest.Config.class})
@Testcontainers
class UploadStorePersistenceTest {

    /** 방송 ID별 종료 시각. 없는 방송은 삭제된 것이다. */
    private static final Map<Long, Instant> ENDED = new HashMap<>();

    @TestConfiguration
    static class Config {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        FakeMembers members() {
            return new FakeMembers();
        }

        @Bean
        BroadcastInfoQueryApi broadcasts() {
            return new BroadcastInfoQueryApi() {
                @Override
                public Optional<BroadcastOverview> findOverview(long id) {
                    return Optional.ofNullable(ENDED.get(id)).map(at -> new BroadcastOverview(id, "t", at, at));
                }

                @Override
                public List<BroadcastOverview> findOverviews(Collection<Long> ids) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public List<StartedBroadcast> findStartedBroadcasts(Instant after, long id, Instant before, int limit) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final BroadcastStatusView BROADCAST =
            new BroadcastStatusView(10, 20, BroadcastState.ENDED, null, HEX);
    private static final Instant MODIFIED = Instant.parse("2026-12-29T00:30:00Z");
    private static final Overrun NO_OVERRUN = new Overrun(null, false, 0, 0, Overrun.Cause.NONE);
    private static final String ETAG = "0123456789abcdef0123456789abcdef-1";

    @Autowired
    private RecordingStore store;
    @Autowired
    private PostprocessStore postprocess;
    @Autowired
    private UploadStore uploads;
    @Autowired
    private FakeMembers members;
    @Autowired
    private RecordingRepository recordings;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    @BeforeEach
    void broadcastEndedJustNow() {
        ENDED.clear();
        ENDED.put(10L, Instant.now());
        members.statuses.clear();
    }

    @AfterEach
    void clean() {
        jdbc.execute("TRUNCATE recordings, recording_segments, recording_results, recording_timeline, recording_gaps "
                + "RESTART IDENTITY CASCADE");
    }

    private static RecordingFile file(int second) {
        return RecordingFile.fromName(HEX, "2026-12-29_00-00-%02d-000000_Z.mp4".formatted(second)).orElseThrow();
    }

    private static FolderListing listing(RecordingFile... files) {
        return FolderListing.of(Arrays.stream(files).map(file -> new ObservedFile(file, 100, MODIFIED)).toList());
    }

    private Recording recording() {
        return recordings.findByBroadcastId(10).orElseThrow();
    }

    /** 파일 둘(초 1, 2)을 후처리까지 마친 녹화의 업로드 작업. */
    private UploadJob processed() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1), file(2)));
        close(file(1));
        close(file(2));
        store.finishIngest(recording().getId(), listing(file(1), file(2)), Map.of());
        return postprocess("a".repeat(64), 190);
    }

    private UploadJob postprocess(String sha256, long size) {
        ProcessJob job = postprocess.claim(recording().getId()).orElseThrow();
        RecordingResult result = RecordingResult.of(job.recordingId(), job.token(),
                new Measures(2000, 200, true, false, 0, 0, NO_OVERRUN)).withFile(new ResultFile(
                        "processed/" + HEX + "/" + job.token() + ".mp4", size, 2000, sha256,
                        sha256 == null ? null : MODIFIED));
        assertThat(postprocess.confirm(job, ProcessOutcome.processed(result, List.of(), List.of()))).isTrue();
        return uploads.findUploadable().get(0);
    }

    private void close(RecordingFile file) {
        store.close(recording().getId(), file.relativePath(), CloseEvidence.INDIRECT, null,
                FileLookup.found(100, MODIFIED));
    }

    private Map<String, Object> result() {
        return jdbc.queryForMap("SELECT * FROM recording_results");
    }

    // ---- 공개 전환 ----

    @Test
    void publishesTheStoredObjectAndTheCompletionTimeTogether() {
        UploadJob job = processed();
        Instant before = Instant.now().minusSeconds(1);

        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.PUBLISHED);

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(recording().getPublishedAt()).as("처리 완료 시각(RC-T007)").isAfter(before);
        assertThat(jdbc.queryForObject("SELECT broadcast_ended_at FROM recordings", java.sql.Timestamp.class))
                .as("만료의 기준 시각도 같은 트랜잭션에서 남는다(RC-T081)")
                .isEqualTo(java.sql.Timestamp.from(ENDED.get(10L).truncatedTo(java.time.temporal.ChronoUnit.MICROS)));
        assertThat(result()).containsEntry("object_key", "recordings/" + HEX + "/" + job.token() + ".mp4")
                .containsEntry("object_etag", ETAG);
        assertThat(uploads.findUploadable()).isEmpty();
        assertThat(uploads.settle(job)).isEqualTo(Publication.PUBLISHED);
    }

    /** 불완전하다고 판정한 녹화는 결과 파일이 있어도 공개하지 않는다(RC-T015). */
    @Test
    void neverPublishesAWithheldRecording() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        close(file(1));
        store.finishIngest(recording().getId(), listing(file(1)), Map.of());
        ProcessJob job = postprocess.claim(recording().getId()).orElseThrow();
        String path = "processed/" + HEX + "/" + job.token() + ".mp4";
        RecordingResult result = RecordingResult.of(job.recordingId(), job.token(),
                new Measures(2000, 200, true, false, 0, 0, NO_OVERRUN))
                .withFile(new ResultFile(path, 190, 2000, "a".repeat(64), MODIFIED));
        assertThat(postprocess.confirm(job, ProcessOutcome.withheld(HoldReason.UNDETERMINED, result, List.of())))
                .isTrue();

        assertThat(uploads.findUploadable()).isEmpty();
        assertThat(uploads.publish(new UploadJob(job.recordingId(), 10, 20, HEX, job.token(), path, 190,
                "a".repeat(64), MODIFIED, null), ETAG)).isNotEqualTo(Publication.PUBLISHED);
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording().getPublishedAt()).isNull();
        assertThat(uploads.sumStoredBytes()).isZero();
    }

    /** 응답을 잃어 같은 공개를 다시 해도 결과와 시각이 그대로다. */
    @Test
    void repeatingAPublicationChangesNothing() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        Instant first = recording().getPublishedAt();

        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.PUBLISHED);
        assertThat(recording().getPublishedAt()).isEqualTo(first);
    }

    /** 올리는 동안 탈퇴했다. 정지는 막지 않는다(RC-D080 (1)). */
    @Test
    void doesNotPublishForAWithdrawnOwner() {
        UploadJob job = processed();
        assertThat(job.ownerId()).isEqualTo(20);
        members.statuses.put(20L, MemberAccountStatus.WITHDRAWN);

        assertThat(uploads.isWanted(job)).isFalse();
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.UNUSED);
        assertThat(uploads.settle(job)).isEqualTo(Publication.UNUSED);
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(result().get("object_key")).isNull();

        members.statuses.put(20L, MemberAccountStatus.DISABLED);
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.PUBLISHED);
    }

    @Test
    void doesNotPublishADeletedBroadcast() {
        UploadJob job = processed();
        ENDED.clear();

        assertThat(uploads.isWanted(job)).isFalse();
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.UNUSED);
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(result()).containsEntry("object_key", null);
    }

    @Test
    void doesNotPublishAfterThirtyDays() {
        UploadJob job = processed();
        ENDED.put(10L, Instant.now().minus(Duration.ofDays(30)).plusSeconds(60));
        assertThat(uploads.isWanted(job)).isTrue();

        ENDED.put(10L, Instant.now().minus(Duration.ofDays(30)));
        assertThat(uploads.isWanted(job)).isFalse();
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.UNUSED);
    }

    /** DB 반영이 실패하면 아무것도 남지 않고, 결과는 유효하므로 객체를 지우면 안 된다. */
    @Test
    void aFailedPublicationLeavesTheResultPending() {
        UploadJob job = processed();
        jdbc.execute("ALTER TABLE recording_results ADD CONSTRAINT ck_test_fail CHECK (object_key IS NULL)");
        try {
            assertThatThrownBy(() -> uploads.publish(job, ETAG)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("ALTER TABLE recording_results DROP CONSTRAINT ck_test_fail");
        }
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(uploads.settle(job)).isEqualTo(Publication.PENDING);
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.PUBLISHED);
    }

    @Test
    void anInvalidatedResultIsUnused() {
        UploadJob job = processed();
        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));

        assertThat(uploads.settle(job)).isEqualTo(Publication.UNUSED);
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.UNUSED);
        assertThat(uploads.fail(job, 1)).isFalse();
        assertThat(uploads.findUploadable()).isEmpty();
    }

    @Test
    void recordsAnUploadThatCannotSucceed() {
        UploadJob job = processed();

        assertThat(uploads.fail(job, 1234)).isTrue();

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.FAILED);
        assertThat(recording().getFailedStage()).isEqualTo(ProcessStage.UPLOAD);
        assertThat(recording().getFailedElapsedMs()).isEqualTo(1234);
        assertThat(uploads.findUploadable()).isEmpty();
    }

    /** RC-BE-04로 되돌린 기간에 만든 결과에는 해시가 없다. 대상에는 보여야 업로드하지 않고 실패로 남길 수 있다. */
    @Test
    void listsAResultWithoutAHashSoThatItCanBeRefused() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        close(file(1));
        store.finishIngest(recording().getId(), listing(file(1)), Map.of());

        UploadJob job = postprocess(null, 190);

        assertThat(job.sha256()).isNull();
        assertThatThrownBy(() -> jdbc.update("UPDATE recording_results SET object_key = ?, object_etag = 'x'",
                job.objectKey())).as("해시 없이 공개할 수 없다").isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- 공개 전환과 구간 등록의 동시 실행(RC-T065) ----

    /** 먼저 연 트랜잭션이 끝나기 전에 다른 쪽을 부르고, 그 잠금을 기다리는 것을 DB에서 본 뒤 커밋한다. 못 봐도 두 트랜잭션을 끝내고 나간다. */
    private <T> T commitFirst(Runnable first, java.util.concurrent.Callable<T> second) throws Exception {
        CompletableFuture<Integer> written = new CompletableFuture<>();
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> holding = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                first.run();
                written.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }));
            int holder = written.get(20, TimeUnit.SECONDS);
            Future<T> waiting = pool.submit(second);
            awaitBlockedBy(holder, waiting);
            release.countDown();
            holding.get(20, TimeUnit.SECONDS);
            return waiting.get(20, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdown();
            if (!pool.awaitTermination(20, TimeUnit.SECONDS)) {
                pool.shutdownNow();
            }
        }
    }

    private void awaitBlockedBy(int holder, Future<?> waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                Integer.class, holder) == 0) {
            assertThat(waiting.isDone()).as("잠금을 기다리지 않고 끝났다").isFalse();
            assertThat(System.nanoTime() - deadline).as("10초 안에 잠금 대기를 보지 못했다").isNegative();
            Thread.sleep(20);
        }
    }

    @Test
    void aFileRegisteredFirstPreventsThePublication() throws Exception {
        UploadJob job = processed();

        Publication result = commitFirst(
                () -> store.register(BROADCAST, Admission.allowed(), List.of(file(3))),
                () -> uploads.publish(job, ETAG));

        assertThat(result).isEqualTo(Publication.UNUSED);
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(recording().getResultInvalidatedAt()).isNotNull();
        assertThat(segment(3).isRegisteredAfterPublish()).isFalse();
        assertThat(uploads.findUncleaned()).as("공개하지 않았으니 지울 것도 없다").isEmpty();
    }

    @Test
    void aFileRegisteredAfterThePublicationIsLateAndKept() throws Exception {
        UploadJob job = processed();

        commitFirst(() -> uploads.publish(job, ETAG), () -> {
            store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
            return null;
        });

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(recording().getResultInvalidatedAt()).isNull();
        assertThat(segment(3).isRegisteredAfterPublish()).isTrue();
        assertThat(cleanable(job)).containsExactly(file(1).relativePath(), file(2).relativePath());
    }

    /** 어느 쪽이 이겨도 새 파일은 정리 대상이 되지 않고, 두 결과가 섞이지 않는다. */
    @RepeatedTest(20)
    void racingRegistrationAndPublicationNeverMixes() throws Exception {
        UploadJob job = processed();
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Publication published;
        try {
            Future<Publication> publishing = pool.submit(() -> {
                start.await();
                return uploads.publish(job, ETAG);
            });
            Future<?> registering = pool.submit(() -> {
                start.await();
                store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
                return null;
            });
            published = publishing.get(20, TimeUnit.SECONDS);
            registering.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        boolean won = published == Publication.PUBLISHED;
        assertThat(recording().getStatus()).isEqualTo(won ? RecordingStatus.PUBLISHED : RecordingStatus.RECORDING);
        assertThat(segment(3).isRegisteredAfterPublish()).isEqualTo(won);
        assertThat(uploads.findUncleaned()).hasSize(won ? 1 : 0);
        if (won) {
            assertThat(cleanable(job)).doesNotContain(file(3).relativePath());
        }
    }

    // ---- 정리 대상 ----

    private RecordingSegment segment(int second) {
        return recordings.findSegments(recording().getId()).stream()
                .filter(s -> s.getRelativePath().equals(file(second).relativePath())).findFirst().orElseThrow();
    }

    private List<String> cleanable(UploadJob job) {
        return uploads.startCleaning(job).orElseThrow().stream().map(RecordingSegment::getRelativePath).toList();
    }

    @Test
    void nothingIsCleanableBeforeThePublication() {
        UploadJob job = processed();
        assertThat(uploads.findUncleaned()).isEmpty();
        assertThat(uploads.startCleaning(job)).isEmpty();
        assertThat(result().get("local_cleaning_started_at")).isNull();
    }

    /** 공개한 뒤 파일이 바뀌어도 기록은 후처리가 본 값 그대로다. 새 값으로 바꾸면 정리가 바뀐 파일을 "기록과 같다"고 보고 지운다. */
    @Test
    void aFileChangedAfterThePublicationKeepsItsRecordedSize() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        long id = recording().getId();
        Instant closedAt = segment(2).getClosedAt();

        store.close(id, file(2).relativePath(), CloseEvidence.HOOK, Duration.ofSeconds(9),
                FileLookup.found(180, MODIFIED.plusSeconds(4)));
        store.reopenIfChanged(id, file(2).relativePath(), FileLookup.found(180, MODIFIED.plusSeconds(4)), closedAt);

        assertThat(segment(2).matches(100, MODIFIED)).isTrue();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(recording().getIngestFinishedAt()).isNotNull();
    }

    /** 늦은 파일은 마감까지 기록하되 공개를 바꾸지 않는다. RC-BE-06이 다시 판정할 때 쓴다. */
    @Test
    void aLateFileIsClosedWithoutTouchingThePublication() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
        close(file(3));

        assertThat(segment(3).isClosed()).isTrue();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(cleanable(job)).hasSize(2);
        assertThat(recordings.findOpen()).isEmpty();
    }

    @Test
    void excessFilesFoundAfterPostprocessingAreNotCleaned() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        long id = recording().getId();
        store.requestStop(id, StopReason.DURATION_LIMIT, listing(file(1)), new Usage(1, 1));
        store.resolveBoundary(id, listing(file(1)));
        close(file(1));
        store.finishIngest(id, listing(file(1)), Map.of());
        store.markStopApplied(id);
        store.markStopConfigRemoved(id);
        UploadJob job = postprocess("a".repeat(64), 190);
        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
        uploads.publish(job, ETAG);

        assertThat(cleanable(job)).containsExactly(file(1).relativePath());
    }

    @Test
    void cleaningIsRecordedOnce() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        assertThat(uploads.findUncleaned()).singleElement().satisfies(uncleaned -> {
            assertThat(uncleaned.objectEtag()).isEqualTo(ETAG);
            assertThat(uncleaned.fileModifiedAt()).isEqualTo(MODIFIED);
        });
        uploads.markCleaned(job);
        assertThat(result().get("local_cleaned_at")).as("권한 없이는 끝낼 수 없다").isNull();

        uploads.startCleaning(job);
        uploads.markCleaned(job);

        assertThat(uploads.findUncleaned()).isEmpty();
        assertThat(result().get("local_cleaned_at")).isNotNull();
        assertThat(uploads.startCleaning(job)).as("끝난 정리는 다시 하지 않는다").isEmpty();
    }

    // ---- 정리 권한과 보류의 순서(RC-T085) ----

    /** 보류가 먼저 커밋되면 기다리던 정리는 권한을 얻지 못한다. */
    @Test
    void cleaningCannotStartOnceTheWithholdingCommitted() throws Exception {
        LateFile late = publishedWithALateFile();
        UploadJob job = uploads.findUncleaned().get(0);

        Optional<List<RecordingSegment>> started = commitFirst(
                () -> assertThat(postprocess.judgeLate(late, Optional.of(scanned(late, 9)))).isTrue(),
                () -> uploads.startCleaning(job));

        assertThat(started).isEmpty();
        assertThat(result().get("local_cleaning_started_at")).isNull();
        assertThat(uploads.findUncleaned()).isEmpty();
    }

    /** 정리가 먼저 권한을 얻으면 보류는 그대로 반영되고, 정리는 같은 대상으로 끝까지 이어진다. */
    @Test
    void aWithholdingAfterTheCleaningStartedKeepsItsRightAndItsFiles() throws Exception {
        LateFile late = publishedWithALateFile();
        UploadJob job = uploads.findUncleaned().get(0);

        boolean withheld = commitFirst(() -> assertThat(cleanable(job)).hasSize(2),
                () -> postprocess.judgeLate(late, Optional.of(scanned(late, 9))));

        assertThat(withheld).isTrue();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        Object startedAt = result().get("local_cleaning_started_at");
        assertThat(uploads.findUncleaned()).as("다시 기동해도 이어서 한다").containsExactly(job);
        assertThat(cleanable(job)).containsExactly(file(1).relativePath(), file(2).relativePath());
        assertThat(result().get("local_cleaning_started_at")).as("처음 시각을 둔다").isEqualTo(startedAt);
        uploads.markCleaned(job);
        assertThat(uploads.findUncleaned()).isEmpty();
    }

    /** 권한을 얻은 뒤의 늦은 파일, 바뀐 파일, 중지 요청은 대상 범위를 바꾸지 않는다. */
    @Test
    void theFilesToCleanStayTheSameAfterTheCleaningStarted() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        List<String> before = cleanable(job);
        long id = recording().getId();

        store.addFiles(id, List.of(file(3), file(0)));
        close(file(3));
        store.reopenIfChanged(id, file(2).relativePath(), FileLookup.found(180, MODIFIED), segment(2).getClosedAt());
        store.requestStop(id, StopReason.DURATION_LIMIT, listing(file(1), file(4)), new Usage(1, 1));

        assertThat(cleanable(job)).isEqualTo(before).containsExactly(file(1).relativePath(), file(2).relativePath());
        assertThat(segment(0).isRegisteredAfterPublish()).as("앞선 시각의 파일도 늦은 파일이다").isTrue();
        assertThat(segment(2).matches(100, MODIFIED)).isTrue();
    }

    /** 다른 작업의 결과로는 권한을 얻지 못한다. */
    @Test
    void anotherTokenCannotStartOrFinishTheCleaning() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        UploadJob other = new UploadJob(job.recordingId(), 10, 20, HEX, "ffffffff-ffff-ffff-ffff-ffffffffffff",
                job.relativePath(), 190, job.sha256(), MODIFIED, ETAG);
        assertThat(uploads.startCleaning(other)).isEmpty();
        uploads.startCleaning(job);
        uploads.markCleaned(other);
        assertThat(uploads.startCleaning(other)).isEmpty();
        assertThat(uploads.findUncleaned()).hasSize(1);
    }

    // ---- 공개 뒤 늦은 파일(RC-T073) ----

    private static ScannedFile scanned(LateFile late, double seconds) {
        TrackScan track = new TrackScan(1, 0, Math.round(seconds * 1_000_000), List.of(), List.of(), 0, 0);
        return new ScannedFile(late.segment().getId(), late.segment().getStartedAt(), MODIFIED, 100,
                new FileScan(FileScan.Damage.NONE, List.of(), track, TrackScan.EMPTY));
    }

    private LateFile publishedWithALateFile() {
        uploads.publish(processed(), ETAG);
        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
        assertThat(postprocess.findLateFiles()).as("아직 마감하지 않았다").isEmpty();
        close(file(3));
        return postprocess.findLateFiles().get(0);
    }

    @Test
    void aConfirmedLossWithdrawsThePublicationAndKeepsTheResult() {
        LateFile late = publishedWithALateFile();

        assertThat(postprocess.judgeLate(late, Optional.of(scanned(late, 9)))).isTrue();

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording().getHoldReason()).isEqualTo(HoldReason.LOST);
        assertThat(recording().getWithdrawnAt()).isNotNull();
        assertThat(result().get("object_key")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recording_gaps WHERE kind = 'PUBLISHING'", Long.class))
                .isEqualTo(1);
        assertThat(uploads.sumStoredBytes()).as("객체가 Storage를 계속 쓴다").isEqualTo(190);
        assertThat(uploads.findUncleaned()).isEmpty();
        assertThat(postprocess.findProcessable()).isEmpty();
        assertThat(postprocess.findLateFiles()).isEmpty();
    }

    @Test
    void aSmallOrUnconfirmedLossKeepsThePublicationAndIsJudgedOnce() {
        LateFile late = publishedWithALateFile();
        assertThat(postprocess.judgeLate(late, Optional.of(scanned(late, 2)))).isFalse();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(postprocess.findLateFiles()).isEmpty();

        store.reopenIfChanged(recording().getId(), file(3).relativePath(), FileLookup.found(200, MODIFIED),
                segment(3).getClosedAt());
        store.close(recording().getId(), file(3).relativePath(), CloseEvidence.INDIRECT, null,
                FileLookup.found(200, MODIFIED));
        assertThat(postprocess.findLateFiles()).as("바뀌면 다시 본다").hasSize(1);
        assertThat(postprocess.judgeLate(late, Optional.of(scanned(late, 9)))).as("옛 파일의 판정").isFalse();
        assertThat(postprocess.judgeLate(postprocess.findLateFiles().get(0), Optional.empty())).isFalse();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(postprocess.findLateFiles()).isEmpty();
    }

    /** 이미 기록한 유실에 짧은 손상이 이어지면 더한 값으로 공개를 내릴지 정한다(RC-D089 (4)). */
    @ParameterizedTest
    @CsvSource({"200, false", "201, true"})
    void shortDamageAfterARecordedLossDecidesThePublication(long damagedMs, boolean withdrawn) {
        LateFile late = publishedWithALateFile();
        Instant start = late.segment().getStartedAt();
        jdbc.update("INSERT INTO recording_gaps (recording_id, track, kind, started_at, ended_at) "
                + "VALUES (?, 'VIDEO', 'PUBLISHING', ?, ?)", late.recordingId(), Timestamp.from(start.minusMillis(4_800)),
                Timestamp.from(start));
        TrackScan video = new TrackScan(1, 0, damagedMs * 1_000, List.of(), List.of(), 0, 0);
        ScannedFile scan = new ScannedFile(late.segment().getId(), start, MODIFIED, 100, new FileScan(
                FileScan.Damage.NONE, List.of(), video, TrackScan.EMPTY,
                List.of(new TrackScan.Interval(0, damagedMs * 1_000)), List.of()));

        assertThat(postprocess.judgeLate(late, Optional.of(scan))).isEqualTo(withdrawn);

        assertThat(recording().getStatus()).isEqualTo(withdrawn ? RecordingStatus.WITHHELD : RecordingStatus.PUBLISHED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recording_gaps", Long.class)).isEqualTo(2);
        assertThat(postprocess.judgeLate(late, Optional.of(scan))).as("다시 판정하지 않는다").isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recording_gaps", Long.class)).isEqualTo(2);
    }

    // ---- 객체 장부와 대사(RC-T066·RC-T075) ----

    private static final Instant OLD = Instant.now().minus(Duration.ofDays(8));

    /** 이전 작업이 올렸지만 쓰이지 않은 객체와, 다른 결과로 공개한 녹화. */
    private String orphan() {
        UploadJob before = processed();
        uploads.recordObject(before);
        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
        close(file(3));
        store.finishIngest(recording().getId(), listing(file(1), file(2), file(3)), Map.of());
        UploadJob now = postprocess("a".repeat(64), 190);
        uploads.recordObject(now);
        uploads.publish(now, ETAG);
        jdbc.update("UPDATE recording_objects SET created_at = ?", Timestamp.from(OLD));
        assertThat(uploads.isUnusedObject(now.objectKey(), OLD)).as("쓰는 객체").isFalse();
        return before.objectKey();
    }

    @Test
    void anOldRecordedObjectOfARecordingPublishedWithAnotherIsUnused() {
        String key = orphan();
        assertThat(uploads.isUnusedObject(key, OLD)).isTrue();
        assertThat(uploads.isUnusedObject(key, Instant.now().minus(Duration.ofDays(6)))).as("객체가 7일 미만").isFalse();

        uploads.markObjectDeleted(key);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recording_objects WHERE deleted_at IS NOT NULL",
                Long.class)).isEqualTo(1);
    }

    /** 조건을 하나씩 어긴다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "DELETE FROM recording_objects",
            "UPDATE recording_objects SET created_at = now() - interval '6 days'",
            "UPDATE recordings SET status = 'WITHHELD', hold_reason = 'LOST', withdrawn_at = now()",
            "UPDATE recording_results SET object_key = NULL, object_etag = NULL",
            "UPDATE recording_results SET process_token = 'ffffffff-ffff-ffff-ffff-ffffffffffff'",
            "UPDATE recordings SET stream_path_id = 'ffffffffffffffffffffffffffffffff'"})
    void anObjectIsKeptWhenAnyConditionIsMissing(String change) {
        String key = orphan();
        jdbc.update(change);
        assertThat(uploads.isUnusedObject(key, OLD)).isFalse();
    }

    @Test
    void anObjectOfAWaitingResultIsKept() {
        UploadJob job = processed();
        uploads.recordObject(job);
        jdbc.update("UPDATE recording_objects SET created_at = ?", Timestamp.from(OLD));
        assertThat(uploads.isUnusedObject(job.objectKey(), OLD)).isFalse();
    }

    @Test
    void recordingTheSameObjectAgainRestartsItsAge() {
        UploadJob job = processed();
        uploads.recordObject(job);
        jdbc.update("UPDATE recording_objects SET created_at = ?, deleted_at = now()", Timestamp.from(OLD));
        uploads.recordObject(job);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recording_objects WHERE deleted_at IS NULL "
                + "AND created_at > now() - interval '1 minute'", Long.class)).isEqualTo(1);
    }

    @Test
    void onlyAPublishedResultOfALiveBroadcastIsRestored() {
        UploadJob job = processed();
        assertThat(uploads.isRestorable(job)).as("공개 전").isFalse();
        uploads.publish(job, ETAG);
        UploadJob published = uploads.findPublished().get(0);
        assertThat(published.objectKey()).isEqualTo(job.objectKey());
        assertThat(uploads.isRestorable(published)).isTrue();

        assertThat(uploads.markObjectMissing(published)).isTrue();
        assertThat(uploads.markObjectMissing(published)).as("처음 한 번만 알린다").isFalse();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(uploads.confirmRestored(published)).isTrue();
        assertThat(result().get("object_missing_at")).isNull();

        uploads.markObjectMissing(published);
        uploads.markObjectsFound(Set.of("other"));
        assertThat(result().get("object_missing_at")).isNotNull();
        uploads.markObjectsFound(Set.of(published.objectKey()));
        assertThat(result().get("object_missing_at")).isNull();

        members.statuses.put(20L, MemberAccountStatus.WITHDRAWN);
        assertThat(uploads.isRestorable(published)).as("탈퇴").isFalse();
        uploads.markObjectMissing(published);
        assertThat(uploads.confirmRestored(published)).as("올리는 동안 탈퇴").isFalse();
        assertThat(result().get("object_missing_at")).as("객체를 지우므로 없다는 기록을 둔다").isNotNull();
        members.statuses.clear();

        ENDED.put(10L, Instant.now().minus(Duration.ofDays(31)));
        assertThat(uploads.isRestorable(published)).as("만료").isFalse();
        assertThat(uploads.confirmRestored(published)).isFalse();
        ENDED.clear();
        assertThat(uploads.isRestorable(published)).as("삭제").isFalse();
    }

    // ---- 전체 용량 ----

    @Test
    void countsEachResultOnceWhileWaitingAndAfterPublication() {
        assertThat(uploads.sumStoredBytes()).isZero();
        UploadJob job = processed();
        assertThat(uploads.sumStoredBytes()).isEqualTo(190);

        uploads.publish(job, ETAG);
        assertThat(uploads.sumStoredBytes()).isEqualTo(190);
        uploads.startCleaning(job);
        uploads.markCleaned(job);
        assertThat(uploads.sumStoredBytes()).isEqualTo(190);
    }

    @Test
    void doesNotCountInvalidatedOrFailedResults() {
        UploadJob job = processed();
        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
        assertThat(uploads.sumStoredBytes()).isZero();
        assertThat(uploads.settle(job)).isEqualTo(Publication.UNUSED);
    }
}
