package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.recording.app.Admission;
import com.yhs.livestreaming.recording.app.FakeMembers;
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.PostprocessStore;
import com.yhs.livestreaming.recording.app.ProcessJob;
import com.yhs.livestreaming.recording.app.ProcessOutcome;
import com.yhs.livestreaming.recording.app.PurgeStore;
import com.yhs.livestreaming.recording.app.PurgeTarget;
import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.app.RecordingStore;
import com.yhs.livestreaming.recording.app.ReplayEligibility;
import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.app.UploadStore.Publication;
import com.yhs.livestreaming.recording.app.UploadStore;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.Overrun;
import com.yhs.livestreaming.recording.domain.ProcessStage;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingResult.Measures;
import com.yhs.livestreaming.recording.domain.RecordingResult.ResultFile;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 실제 PostgreSQL에서 삭제 표시, 물리 정리의 대상과 보존 순서, 진행 중인 작업과의 경합(RC-T035·RC-T036·RC-T038·RC-T088·RC-T091).
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, RecordingRepositoryAdapter.class, PostprocessRepositoryAdapter.class,
        UploadRepositoryAdapter.class, PurgeRepositoryAdapter.class, ReplayRepositoryAdapter.class, RecordingStore.class, PostprocessStore.class,
        UploadStore.class, PurgeStore.class, ReplayEligibility.class, PurgeStorePersistenceTest.Config.class})
@Testcontainers
class PurgeStorePersistenceTest {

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
    private PurgeStore purges;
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
        jdbc.execute("TRUNCATE recordings, recording_segments, recording_results, recording_timeline, recording_gaps, "
                + "recording_objects, recording_observations "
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

    private long id() {
        return recording().getId();
    }

    private void expire() {
        jdbc.update("UPDATE recordings SET broadcast_ended_at = now() - interval '30 days 1 minute'");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private static List<Long> ids(List<PurgeTarget> targets) {
        return targets.stream().map(PurgeTarget::recordingId).toList();
    }

    // ---- 삭제 표시와 스키마(RC-T091) ----

    @Test
    void deletesAPublicationAndKeepsItsHistory() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        Instant published = recording().getPublishedAt();

        assertThat(purges.delete(id())).isTrue();
        assertThat(purges.delete(id())).isFalse();

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording().getHoldReason()).isNull();
        assertThat(recording().getPublishedAt()).isEqualTo(published);
        assertThat(recording().getWithdrawnAt()).isEqualTo(recording().getDeletedAt());
    }

    @Test
    void anUnpublishedDeletionLeavesNoPublicationHistory() {
        processed();
        purges.delete(id());
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(recording().getPublishedAt()).isNull();
        assertThat(recording().getWithdrawnAt()).isNull();
    }

    /** 이전 버전이 지운 녹화를 다시 처리하거나 공개하려 해도 DB가 막는다. */
    @ParameterizedTest
    @ValueSource(strings = {"PROCESSING", "PROCESSED", "PUBLISHED"})
    void theDatabaseRefusesToBringADeletedRecordingBack(String status) {
        processed();
        purges.delete(id());
        assertThatThrownBy(() -> jdbc.update("UPDATE recordings SET status = ?, published_at = CASE WHEN ? = "
                + "'PUBLISHED' THEN now() END", status, status)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_recordings_deleted");
    }

    @Test
    void onlyADeletedRecordingMayBeWithheldWithoutAReason() {
        processed();
        assertThatThrownBy(() -> jdbc.update("UPDATE recordings SET status = 'WITHHELD'"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_recordings_hold_reason");
    }

    // ---- 정리 대상 ----

    @Test
    void targetsDeletedAndExpiredRecordingsOnly() {
        processed();
        assertThat(purges.findLocalTargets()).isEmpty();
        expire();
        assertThat(ids(purges.findLocalTargets())).as("공개하지 못한 녹화도 만료된다").containsExactly(id());
        jdbc.update("UPDATE recordings SET broadcast_ended_at = now() - interval '29 days'");
        assertThat(purges.findLocalTargets()).isEmpty();
        purges.delete(id());
        assertThat(purges.findLocalTargets()).containsExactly(new PurgeTarget(id(), HEX));
        assertThat(purges.findObjectTargets()).as("로컬 파일이 먼저다").isEmpty();
    }

    @Test
    void waitsForTheIngest() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        purges.delete(id());
        assertThat(purges.findLocalTargets()).isEmpty();
        store.finishDeleted(id());
        assertThat(purges.findLocalTargets()).hasSize(1);
    }

    @Test
    void waitsForTheRunningMergeOfAnExpiredRecording() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        close(file(1));
        store.finishIngest(id(), listing(file(1)), Map.of());
        ProcessJob job = postprocess.claim(id()).orElseThrow();
        expire();
        assertThat(purges.findLocalTargets()).as("병합이 원본을 읽는 중이다").isEmpty();
        postprocess.release(job);
        assertThat(ids(purges.findLocalTargets())).containsExactly(id());
    }

    @Test
    void aFailureWaitsInTheDatabase() {
        processed();
        purges.delete(id());
        purges.localFailed(id());
        assertThat(purges.findLocalTargets()).isEmpty();
        assertThat(recording().getLocalPurgeNextAt()).isAfter(Instant.now().plusSeconds(590));
        jdbc.update("UPDATE recordings SET local_purge_next_at = now() - interval '1 second'");
        assertThat(purges.findLocalTargets()).hasSize(1);
    }

    /** 객체가 남아 있으면 이미 발급한 URL로 계속 재생된다. */
    @Test
    void aLocalFailureDoesNotDelayTheObject() {
        UploadJob job = processed();
        uploads.recordObject(job);
        uploads.publish(job, ETAG);
        purges.delete(id());
        purges.localFailed(id());
        assertThat(ids(purges.findObjectTargets())).containsExactly(id());

        assertThat(purges.prepareObjects(id())).containsExactly(job.objectKey());
        uploads.markObjectDeleted(job.objectKey());
        assertThat(purges.finish(id())).as("로컬 파일이 남았다").isFalse();
        assertThat(count("recording_segments")).isEqualTo(2);
        assertThat(purges.findObjectTargets()).as("남은 객체가 없으면 로컬 정리를 기다린다").isEmpty();

        assertThat(purges.markLocalPurged(id())).isTrue();
        assertThat(ids(purges.findObjectTargets())).containsExactly(id());
        assertThat(purges.finish(id())).isTrue();
        assertThat(count("recording_segments")).isZero();
    }

    // ---- 만료된 녹화의 늦은 Hook(RC-T090) ----

    @Test
    void aLateFileDoesNotReopenAnExpiredRecording() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        close(file(1));
        store.finishIngest(id(), listing(file(1)), Map.of());
        postprocess.fail(postprocess.claim(id()).orElseThrow(), ProcessStage.MERGE, 1);
        expire();
        store.register(BROADCAST, Admission.allowed(), List.of(file(2)));
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.FAILED);
        assertThat(count("recording_segments")).isEqualTo(1);
    }

    // ---- 객체와 하위 자료의 보존 순서(RC-T088) ----

    @Test
    void keepsTheDetailsUntilEveryObjectIsConfirmedGone() {
        UploadJob job = processed();
        uploads.recordObject(job);
        uploads.publish(job, ETAG);
        purges.delete(id());
        purges.markLocalPurged(id());
        assertThat(ids(purges.findObjectTargets())).containsExactly(id());

        assertThat(purges.prepareObjects(id())).containsExactly(job.objectKey());
        assertThat(purges.finish(id())).as("아직 지우지 않은 객체가 있다").isFalse();
        assertThat(count("recording_segments")).isEqualTo(2);
        assertThat(count("recording_results")).isEqualTo(1);

        uploads.markObjectDeleted(job.objectKey());
        assertThat(purges.finish(id())).isTrue();
        for (String table : List.of("recording_segments", "recording_results", "recording_timeline", "recording_gaps",
                "recording_observations")) {
            assertThat(count(table)).as(table).isZero();
        }
        assertThat(count("recordings")).isEqualTo(1);
        assertThat(count("recording_objects")).isEqualTo(1);
        assertThat(purges.findObjectTargets()).isEmpty();
    }

    /** 장부가 생기기 전 버전이 올린 객체. 하위 자료를 지우면 이름을 알 수 없다. */
    @Test
    void movesAnUnrecordedObjectToTheLedgerFirst() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        purges.delete(id());
        purges.markLocalPurged(id());
        assertThat(count("recording_objects")).isZero();
        assertThat(purges.prepareObjects(id())).containsExactly(job.objectKey());
        assertThat(count("recording_objects")).isEqualTo(1);
    }

    @Test
    void anObjectAlreadyDeletedIsNotAskedForAgain() {
        UploadJob job = processed();
        uploads.recordObject(job);
        uploads.markObjectDeleted(job.objectKey());
        purges.delete(id());
        purges.markLocalPurged(id());
        assertThat(purges.prepareObjects(id())).isEmpty();
        assertThat(purges.finish(id())).isTrue();
    }

    /** 응답을 잃은 업로드가 나중에 완성됐다. 7일을 기다리지 않지만 장부와 녹화 행으로 확인한다. */
    @Test
    void aLateObjectOfAPurgedRecordingIsUnusedAtOnce() {
        UploadJob job = processed();
        uploads.recordObject(job);
        assertThat(uploads.isUnusedObject(job.objectKey(), Instant.now())).isFalse();
        purges.delete(id());
        assertThat(uploads.isUnusedObject(job.objectKey(), Instant.now())).as("정리하는 중에는 정리가 맡는다").isFalse();
        purges.markLocalPurged(id());
        uploads.markObjectDeleted(job.objectKey());
        purges.finish(id());
        assertThat(uploads.isUnusedObject(job.objectKey(), Instant.now())).isTrue();

        String unknown = job.objectKey().replace(job.token(), "00000000-0000-0000-0000-000000000000");
        assertThat(uploads.isUnusedObject(unknown, Instant.now())).as("장부에 없다").isFalse();
        jdbc.update("UPDATE recordings SET stream_path_id = ?", "f".repeat(32));
        assertThat(uploads.isUnusedObject(job.objectKey(), Instant.now())).as("이 녹화의 이름이 아니다").isFalse();
    }

    @Test
    void theStoredBytesDropOnlyAfterTheObjectIsGone() {
        UploadJob published = processed();
        uploads.publish(published, ETAG);
        purges.delete(id());
        assertThat(uploads.sumStoredBytes()).isEqualTo(190);
        purges.markLocalPurged(id());
        purges.prepareObjects(id());
        uploads.markObjectDeleted(published.objectKey());
        purges.finish(id());
        assertThat(uploads.sumStoredBytes()).isZero();
    }

    /** 올렸지만 공개하기 전에 지웠다. 객체가 있을 수 있는 동안은 센다. */
    @Test
    void countsAnUploadedButUnpublishedObjectUntilItIsGone() {
        UploadJob job = processed();
        uploads.recordObject(job);
        purges.delete(id());
        assertThat(uploads.sumStoredBytes()).isEqualTo(190);
        uploads.markObjectDeleted(job.objectKey());
        assertThat(uploads.sumStoredBytes()).isZero();
    }

    /** 로컬 파일이 남아 결과 행을 지우지 못해도, 객체가 없는 것을 확인했으면 세지 않는다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theStoredBytesDropWhileTheLocalFilesRemain(boolean expired) {
        UploadJob job = processed();
        uploads.recordObject(job);
        uploads.publish(job, ETAG);
        if (expired) {
            expire();
        } else {
            purges.delete(id());
        }
        purges.localFailed(id());
        assertThat(uploads.sumStoredBytes()).as("객체 삭제를 아직 확인하지 않았다").isEqualTo(190);

        uploads.markObjectDeleted(job.objectKey());
        assertThat(purges.finish(id())).isFalse();
        assertThat(count("recording_results")).isEqualTo(1);
        assertThat(uploads.sumStoredBytes()).isZero();
    }

    /** 장부에는 녹화 하나의 객체가 여럿일 수 있다. 지금 결과의 객체만 본다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyTheObjectOfTheCurrentResultDecidesTheStoredBytes(boolean published) {
        UploadJob job = processed();
        uploads.recordObject(job);
        String gone = job.objectKey().replace(job.token(), "00000000-0000-0000-0000-000000000001");
        String left = job.objectKey().replace(job.token(), "00000000-0000-0000-0000-000000000002");
        jdbc.update("INSERT INTO recording_objects (object_key, recording_id, created_at, deleted_at) "
                + "VALUES (?, ?, now(), now()), (?, ?, now(), NULL)", gone, id(), left, id());
        if (published) {
            uploads.publish(job, ETAG);
            assertThat(uploads.sumStoredBytes()).as("공개 중. 장부가 여러 행이어도 한 번만 센다").isEqualTo(190);
        }
        purges.delete(id());
        assertThat(uploads.sumStoredBytes()).as("다른 객체를 지운 것은 관계없다").isEqualTo(190);
        uploads.markObjectDeleted(job.objectKey());
        assertThat(uploads.sumStoredBytes()).as("다른 객체가 남은 것도 관계없다").isZero();
    }

    // ---- 늦은 파일(④ 조건) ----

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void startsOverForALateFile(boolean purged) {
        processed();
        purges.delete(id());
        purges.markLocalPurged(id());
        if (purged) {
            purges.finish(id());
        }
        assertThat(purges.findLocalTargets()).isEmpty();
        assertThat(purges.again(id())).isTrue();
        assertThat(ids(purges.findLocalTargets())).containsExactly(id());
        assertThat(purges.again(id())).isFalse();
    }

    @Test
    void neverPurgesARecordingThatIsNeitherDeletedNorExpired() {
        processed();
        assertThat(purges.markLocalPurged(id())).isFalse();
        jdbc.update("UPDATE recordings SET local_purged_at = now()");
        assertThat(purges.prepareObjects(id())).isEmpty();
        assertThat(purges.finish(id())).isFalse();
        assertThat(count("recording_segments")).isEqualTo(2);
    }

    // ---- 다시 생기지 않는다(RC-T035) ----

    @Test
    void lateHooksAndFilesDoNotRecreateADeletedRecording() {
        processed();
        purges.delete(id());
        purges.markLocalPurged(id());
        purges.finish(id());

        store.register(BROADCAST, Admission.allowed(), List.of(file(3)));
        store.addFiles(id(), List.of(file(4)));
        assertThat(count("recordings")).isEqualTo(1);
        assertThat(count("recording_segments")).isZero();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(postprocess.findProcessable()).isEmpty();
    }

    @Test
    void aRunningMergeCannotConfirmAfterTheDeletion() {
        store.register(BROADCAST, Admission.allowed(), List.of(file(1)));
        close(file(1));
        store.finishIngest(id(), listing(file(1)), Map.of());
        ProcessJob job = postprocess.claim(id()).orElseThrow();
        purges.delete(id());

        RecordingResult result = RecordingResult.of(job.recordingId(), job.token(),
                new Measures(2000, 200, true, false, 0, 0, NO_OVERRUN)).withFile(new ResultFile(
                        "processed/" + HEX + "/" + job.token() + ".mp4", 190, 2000, "a".repeat(64), MODIFIED));
        assertThat(postprocess.confirm(job, ProcessOutcome.processed(result, List.of(), List.of()))).isFalse();
        assertThat(postprocess.settle(job)).isEqualTo(PostprocessStore.Settlement.LOST);
        assertThat(count("recording_results")).isZero();
    }

    @Test
    void aRunningUploadOrRestoreCannotPublishAfterTheDeletion() {
        UploadJob job = processed();
        purges.delete(id());
        assertThat(uploads.publish(job, ETAG)).isEqualTo(Publication.UNUSED);
        assertThat(uploads.settle(job)).isEqualTo(Publication.UNUSED);
    }

    @Test
    void aRestoredObjectOfADeletedRecordingIsNotKept() {
        UploadJob job = processed();
        uploads.publish(job, ETAG);
        assertThat(uploads.confirmRestored(job)).isTrue();
        purges.delete(id());
        assertThat(uploads.isRestorable(job)).isFalse();
        assertThat(uploads.confirmRestored(job)).isFalse();
        assertThat(uploads.findUncleaned()).as("로컬 파일은 물리 정리가 지운다").isEmpty();
    }

    /** 공개와 삭제가 동시에 커밋돼도 삭제가 이긴다. */
    @Test
    void racingPublicationAndDeletionNeverLeavesItPublished() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 20; i++) {
                UploadJob job = processed();
                CountDownLatch go = new CountDownLatch(1);
                Future<?> publishing = pool.submit(() -> {
                    go.await();
                    return uploads.publish(job, ETAG);
                });
                Future<Boolean> deleting = pool.submit(() -> {
                    go.await();
                    return purges.delete(job.recordingId());
                });
                go.countDown();
                publishing.get(10, TimeUnit.SECONDS);
                assertThat(deleting.get(10, TimeUnit.SECONDS)).isTrue();
                assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
                assertThat(recording().isDeleted()).isTrue();
                clean();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- 방송 삭제와 종료 시각의 확인 대상 ----

    @Test
    void readsRecordingsWhoseBroadcastStillMatters() {
        processed();
        assertThat(purges.findUnpurged(0, 100)).singleElement()
                .satisfies(found -> assertThat(found.broadcastId()).isEqualTo(10));
        assertThat(purges.findUnpurged(id(), 100)).isEmpty();
        purges.delete(id());
        assertThat(purges.findUnpurged(0, 100)).isEmpty();
    }

    @Test
    void fillsTheEndTimeOfAnUnpublishedRecordingOnce() {
        processed();
        Instant ended = Instant.parse("2026-12-01T00:00:00Z");
        assertThat(purges.fillBroadcastEndedAt(id(), ended)).isTrue();
        assertThat(purges.fillBroadcastEndedAt(id(), ended.plusSeconds(1))).isFalse();
        assertThat(recording().getBroadcastEndedAt()).isEqualTo(ended);
    }

    @Test
    void deletesByBroadcast() {
        processed();
        assertThat(purges.deleteOfBroadcast(11)).isEmpty();
        assertThat(purges.deleteOfBroadcast(10)).contains(id());
        assertThat(recording().isDeleted()).isTrue();
        assertThat(purges.deleteOfBroadcast(10)).isEmpty();
    }
}
