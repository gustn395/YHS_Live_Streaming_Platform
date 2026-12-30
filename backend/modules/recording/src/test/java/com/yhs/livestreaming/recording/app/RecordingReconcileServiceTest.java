package com.yhs.livestreaming.recording.app;

import static com.yhs.livestreaming.recording.app.RecordingFixture.BOOT;
import static com.yhs.livestreaming.recording.app.RecordingFixture.BROADCAST;
import static com.yhs.livestreaming.recording.app.RecordingFixture.PATH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.recording.app.MediaPath.VideoCodec;
import com.yhs.livestreaming.recording.app.ReconcileRepository.Reason;
import com.yhs.livestreaming.recording.domain.HoldReason;
import com.yhs.livestreaming.recording.domain.Inclusion;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

/** 방송과 녹화 폴더의 대사(RC-T003·RC-T024·RC-T026·RC-T061·RC-T069·RC-T074). */
class RecordingReconcileServiceTest {

    private static final Duration ROUND = Duration.ofMinutes(10);

    private final RecordingFixture f = new RecordingFixture(Duration.ofMinutes(10), 1_000);
    private final FakeInfo info = new FakeInfo();
    private final FakeLedger ledger = new FakeLedger();
    private RecordingReconcileService service;

    private final class FakeInfo implements BroadcastInfoQueryApi {
        private final Map<Long, StartedBroadcast> started = new TreeMap<>();
        /** 조회할 때마다 받은 (커서 시각, 상한). */
        private final List<Instant[]> queries = new ArrayList<>();
        private boolean fails;
        /** 삭제된 방송은 어느 조회에도 나오지 않는다. */
        private boolean gone;

        @Override
        public Optional<BroadcastOverview> findOverview(long broadcastId) {
            if (fails) {
                throw new IllegalStateException("조회 실패");
            }
            return Optional.ofNullable(gone ? null : started.get(broadcastId))
                    .map(row -> new BroadcastOverview(broadcastId, "t", row.startedAt(), row.endedAt()));
        }

        @Override
        public List<BroadcastOverview> findOverviews(Collection<Long> broadcastIds) {
            if (fails) {
                throw new DataAccessResourceFailureException("test");
            }
            return broadcastIds.stream().map(this::findOverview).flatMap(Optional::stream).toList();
        }

        @Override
        public List<StartedBroadcast> findStartedBroadcasts(Instant after, long afterId, Instant before, int limit) {
            queries.add(new Instant[] {after, before});
            if (fails) {
                throw new DataAccessResourceFailureException("test");
            }
            return started.values().stream().filter(row -> !gone && row.startedAt().isBefore(before)
                            && (row.startedAt().isAfter(after)
                            || row.startedAt().equals(after) && row.broadcastId() > afterId))
                    .sorted(Comparator.comparing(StartedBroadcast::startedAt)
                            .thenComparing(StartedBroadcast::broadcastId)).limit(limit).toList();
        }
    }

    private static final class FakeLedger implements ReconcileRepository {
        private final Map<Long, List<Reason>> failures = new TreeMap<>();
        private final Map<String, long[]> unmatched = new TreeMap<>();

        @Override
        public void recordMissing(long broadcastId, Reason reason, Instant now) {
            failures.computeIfAbsent(broadcastId, id -> new ArrayList<>()).add(reason);
        }

        @Override
        public int resolveRecorded(Instant now) {
            return 0;
        }

        @Override
        public void recordUnmatched(String streamPathId, int files, long bytes, Instant now) {
            unmatched.put(streamPathId, new long[] {files, bytes});
        }
    }

    /** 조건은 실제 쿼리와 같다. 정리 대상과 보존 순서는 PurgeStorePersistenceTest가 본다. */
    private final class FakePurges implements PurgeRepository {
        @Override
        public List<PurgeTarget> findLocalTargets(Instant now, Instant expiredBefore) {
            return f.recordings.rows.values().stream().filter(row -> row.isPurgeable() && row.getLocalPurgedAt() == null
                            && (row.isDeleted() || row.getBroadcastEndedAt() != null
                            && !row.getBroadcastEndedAt().isAfter(expiredBefore)))
                    .map(row -> new PurgeTarget(row.getId(), row.getStreamPathId())).toList();
        }

        @Override
        public List<PurgeTarget> findObjectTargets(Instant now, Instant expiredBefore) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void adoptObject(String objectKey, long recordingId, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Set<String> findRemainingObjects(long recordingId) {
            return Set.of();
        }

        @Override
        public void deleteDetails(long recordingId) {
            f.recordings.segments.removeIf(segment -> segment.getRecordingId() == recordingId);
        }

        @Override
        public List<Unpurged> findUnpurged(long afterId, int limit) {
            return f.recordings.rows.values().stream()
                    .filter(row -> row.getId() > afterId && !row.isDeleted() && row.getPurgedAt() == null).limit(limit)
                    .map(row -> new Unpurged(row.getId(), row.getBroadcastId(), row.getBroadcastEndedAt())).toList();
        }
    }

    private final FakeMembers members = new FakeMembers();
    private final UploadService uploads = mock(UploadService.class);
    private PurgeStore purges;
    private PurgeService purge;

    @BeforeEach
    void setUp() {
        end(BROADCAST, PATH, BOOT, BOOT.plusSeconds(60));
        start();
    }

    private void start() {
        ReplayEligibility eligibility = new ReplayEligibility(info, members, f.clock);
        ReplayRepository replays = mock(ReplayRepository.class);
        when(replays.fillBroadcastEndedAt(anyLong(), any())).thenAnswer(call -> {
            ReflectionTestUtils.setField(f.recordings.rows.get(call.<Long>getArgument(0)), "broadcastEndedAt",
                    call.getArgument(1));
            return true;
        });
        purges = new PurgeStore(f.recordings, mock(UploadRepository.class), new FakePurges(), replays,
                RecordingFixture.transactions(), f.clock);
        purge = new PurgeService(purges, mock(UploadStore.class), f.recordings, f.files, mock(ReplayStorage.class),
                f.clock::nanos);
        service = new RecordingReconcileService(info, f.new Broadcasts(), eligibility, purges, uploads,
                f.files, f.recordings, f.store, f.inspection, ledger,
                new ExcessFiles(f.files, f.recordings, f.store), f.clock, f.clock::nanos);
    }

    private void end(long id, String path, Instant startedAt, Instant endedAt) {
        f.broadcast(id, path, endedAt == null ? BroadcastState.LIVE : BroadcastState.ENDED);
        info.started.put(id, new StartedBroadcast(id, 20, path, startedAt, endedAt));
    }

    private void round() {
        f.clock.advance(ROUND);
        service.tick();
    }

    // ---- 녹화가 없는 방송(RC-T003·RC-T069) ----

    @Test
    void anEndedBroadcastWithFilesGetsItsRecording() {
        String file = f.writeFile(BOOT, 10);
        round();
        f.ticks(6);

        assertThat(f.recording().isAdmitted()).isTrue();
        assertThat(f.segments()).extracting(RecordingSegment::getRelativePath).containsExactly(file);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(ledger.failures).isEmpty();
    }

    /** 제한이 시작되기 전에 끝난 방송의 파일은 모두 제한 전에 시작했다(RC-D026 (4)). 재시작해 시계를 다시 재지 못해도 알 수 있다. */
    @Test
    void aBroadcastThatEndedBeforeTheAdmissionLimitIsAnExistingRecording() {
        f.writeFile(BOOT, 10);
        f.clock.advance(Duration.ofMinutes(5));
        restartWithFullStorage();
        round();
        f.ticks(12);

        assertThat(f.recording().isAdmitted()).isTrue();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
    }

    @Test
    void aBroadcastThatEndedDuringTheAdmissionLimitIsNotAssumedToBeOlder() {
        f.writeFile(BOOT, 10);
        restartWithFullStorage();
        round();
        f.ticks(2);
        assertThat(f.recording().isAdmitted()).isFalse();
    }

    private void restartWithFullStorage() {
        f.storedBytes = 1_000;
        f.restart();
        f.capacity.check();
        start();
    }

    /** 폴더 설정이 틀려도 파일이 없어 보인다. 녹화 불가로 확정하지 않는다. */
    @Test
    void aBroadcastWithoutFilesIsRecordedButNotDecided() {
        round();
        round();
        assertThat(f.recordings.rows).isEmpty();
        assertThat(ledger.failures.get(BROADCAST)).containsExactly(Reason.NO_FILE, Reason.NO_FILE);

        f.writeFile(BOOT, 10);
        round();
        f.tick();
        assertThat(f.recordings.rows).hasSize(1);
    }

    @Test
    void anUnreadableFolderIsNotAnEmptyOne() {
        f.files.readable = false;
        round();
        assertThat(ledger.failures.get(BROADCAST)).containsExactly(Reason.UNREADABLE);
    }

    @Test
    void liveAndLongEndedBroadcastsAreLeftAlone() {
        end(11, "1".repeat(32), BOOT, null);
        end(12, "2".repeat(32), BOOT.minus(Duration.ofDays(31)), BOOT.minus(Duration.ofDays(30)));
        f.writeFile("2".repeat(32), BOOT.minus(Duration.ofDays(31)), 10);
        round();
        f.ticks(2);

        assertThat(ledger.failures).containsOnlyKeys(BROADCAST);
        assertThat(f.recordings.findByBroadcastId(12)).isEmpty();
    }

    @Test
    void readsEverythingAtStartAndOnceADayAndOverlapsAnHourOtherwise() {
        round();
        Instant first = f.clock.instant();
        assertThat(info.queries.get(0)).containsExactly(Instant.EPOCH, first);
        round();
        assertThat(info.queries.get(1)).containsExactly(first.minus(Duration.ofHours(1)), f.clock.instant());

        f.clock.advance(Duration.ofDays(1));
        service.tick();
        assertThat(info.queries.get(2)[0]).isEqualTo(Instant.EPOCH);
    }

    /** 처리하지 못한 범위를 지나치면 하루 동안 다시 보지 않는다. */
    @Test
    void thePositionMovesOnlyAfterTheWholeRangeWasHandled() {
        round();
        Instant handled = f.clock.instant();
        info.fails = true;
        round();
        round();
        info.fails = false;
        round();
        assertThat(info.queries.get(3)[0]).isEqualTo(handled.minus(Duration.ofHours(1)));

        f.files.readable = false;
        end(13, "3".repeat(32), f.clock.instant(), f.clock.instant().plusSeconds(1));
        Instant before = f.clock.instant();
        round();
        round();
        assertThat(info.queries.get(5)[0]).as("읽지 못한 방송이 있는 범위를 다시 본다")
                .isEqualTo(before.minus(Duration.ofHours(1)));
    }

    @Test
    void readsMoreThanOnePageWithOneUpperBound() {
        for (int i = 0; i < 150; i++) {
            end(100 + i, "%032x".formatted(1000 + i), BOOT.plusSeconds(i / 3), BOOT.plusSeconds(100));
        }
        round();
        assertThat(ledger.failures).hasSize(151);
        assertThat(info.queries).hasSize(2);
        assertThat(info.queries.get(0)[1]).isEqualTo(info.queries.get(1)[1]);
    }

    // ---- 수집을 끝낸 녹화의 폴더(RC-T024·RC-T026·RC-T061·RC-T071) ----

    private String finished() {
        String file = f.writeFile(BOOT, 10);
        f.created(file);
        f.completed(file, "5");
        f.ticks(2);
        assertThat(f.recordings.findOpen()).isEmpty();
        return file;
    }

    private void processed() {
        f.recording().startProcessing("t", f.clock.instant());
        f.recording().completeProcessing("t");
    }

    @Test
    void aFileWhoseHookWasLostReopensTheRecording() {
        finished();
        processed();
        f.writeFile(BOOT.plusSeconds(20), 10);
        round();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        f.ticks(5);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
        assertThat(f.segments()).hasSize(2);
        processed();

        round();
        round();
        assertThat(f.recording().getStatus()).as("같은 변경으로 반복하지 않는다").isEqualTo(RecordingStatus.PROCESSED);
    }

    @Test
    void aChangedFileReopensTheRecording() {
        String file = finished();
        processed();
        f.files.put(file, 20, f.clock.instant());
        round();
        assertThat(f.recording().getIngestFinishedAt()).isNull();
    }

    @Test
    void anUnreadableFolderChangesNothing() {
        finished();
        processed();
        f.files.readable = false;
        round();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
    }

    /** 중지 뒤의 초과 파일이 후처리를 시작한 뒤에 나타났다. 두 번 같은 모습일 때 마감하고 지운다. */
    @ParameterizedTest
    @EnumSource(value = MemberAccountStatus.class, names = {"ACTIVE", "WITHDRAWN"})
    void anExcessFileFoundAfterPostprocessingIsClosedAndDeleted(MemberAccountStatus owner) {
        members.statuses.put(20L, owner); // 탈퇴는 공개만 막고 파일 정리는 막지 않는다
        String file = f.writeFile(BOOT, 10);
        f.media.paths.put(PATH, MediaPath.publishing("c1", BOOT, VideoCodec.H264));
        f.broadcast(BroadcastState.LIVE);
        f.created(file);
        f.files.put(file, 1_000, f.clock.instant());
        f.ticks(8);
        f.completed(file, "9");
        f.broadcast(BroadcastState.ENDED);
        f.media.paths.clear();
        f.ticks(4);
        assertThat(f.recordings.findOpen()).isEmpty();
        processed();

        String excess = f.writeFile(BOOT.plusSeconds(30), 10);
        round();
        f.files.put(excess, 20, f.clock.instant());
        round();
        assertThat(f.files.content).as("그 사이 바뀌었다").containsKey(excess);
        round();

        assertThat(f.files.deleted).containsExactly(excess);
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        RecordingSegment segment = f.segments().get(1);
        assertThat(f.recording().inclusionOf(segment)).isEqualTo(Inclusion.EXCESS);
        assertThat(segment.getExcessDeletedAt()).isNotNull();
    }

    @Test
    void aRecordingUnderInspectionIsLeftToTheInspection() {
        String file = f.writeFile(BOOT, 10);
        f.created(file);
        int before = f.segments().size();
        f.writeFile(BOOT.plusSeconds(20), 10);
        round();
        assertThat(f.segments()).hasSize(before);
    }

    @Test
    void aFileAddedAfterPublicationIsClosedButKept() {
        finished();
        processed();
        f.recording().publish("t", f.clock.instant(), f.clock.instant());
        String late = f.writeFile(BOOT.plusSeconds(20), 10);
        round();
        round();
        assertThat(f.segments().get(1).isClosed()).isTrue();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(f.files.content).containsKey(late);
    }

    @Test
    void returnedSourcesReopenARecordingThatWasWithheldForThem() {
        String file = finished();
        Recording recording = f.recording();
        recording.reopenIngest(true, f.clock.instant());
        recording.finishIngestHeld(HoldReason.LOST, "h", f.clock.instant());
        FileLookup source = f.files.content.remove(file);
        f.writeFile(BOOT.plusSeconds(20), 10);
        round();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);

        f.files.content.put(file, source);
        round();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.RECORDING);
        f.ticks(5);
        assertThat(f.recording().getIngestFinishedAt()).isNotNull();
    }

    /** 30일이 지나면 다시 처리하지 않는다. 남은 파일은 물리 정리가 지운다. */
    @Test
    void expiredRecordingsAreNotReopened() {
        finished();
        processed();
        f.writeFile(BOOT.plusSeconds(20), 10);
        f.clock.advance(Duration.ofDays(31));
        round();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
    }

    // ---- 주인을 찾을 수 없는 폴더(RC-T074) ----

    /** DB를 잘못 연결해도 모든 폴더가 이렇게 보인다. */
    @Test
    void foldersWithoutABroadcastAreOnlyCounted() {
        String path = "9".repeat(32);
        f.writeFile(path, BOOT, 10);
        f.writeFile(path, BOOT.plusSeconds(9), 30);
        for (int i = 0; i < 5; i++) {
            round();
        }
        f.clock.advance(Duration.ofDays(365));
        round();

        assertThat(ledger.unmatched).containsOnlyKeys(path);
        assertThat(ledger.unmatched.get(path)).containsExactly(2, 40);
        assertThat(f.files.deleted).isEmpty();
    }

    @Test
    void oneFailingFolderDoesNotStopTheOthers() {
        f.writeFile("8".repeat(32), BOOT, 10);
        f.writeFile("9".repeat(32), BOOT, 10);
        f.files.unreadableFolders.add("8".repeat(32));
        round();
        assertThat(ledger.unmatched).containsOnlyKeys("9".repeat(32));
    }

    @Test
    void stoppingEndsTheRoundEarly() {
        service.stop();
        round();
        assertThat(info.queries).isEmpty();
    }

    // ---- 이벤트 없이 찾는 방송 삭제(RC-T086) ----

    private void broadcastGone() {
        f.broadcasts.clear();
        info.gone = true;
    }

    @Test
    void aBroadcastMissingTwiceInARowIsDeleted() {
        finished();
        broadcastGone();
        round();
        assertThat(f.recording().isDeleted()).as("한 번의 누락").isFalse();
        round();
        assertThat(f.recording().isDeleted()).isTrue();
        verify(uploads).cancel(f.recording().getId());
    }

    @Test
    void missesLessThanTenMinutesApartAreNotEnough() {
        finished();
        broadcastGone();
        round();
        f.clock.advance(Duration.ofMinutes(9));
        service.tick();
        assertThat(f.recording().isDeleted()).isFalse();
        f.clock.advance(Duration.ofMinutes(1));
        service.tick();
        assertThat(f.recording().isDeleted()).isTrue();
    }

    @Test
    void aFailedLookupIsNoEvidenceAndAnAppearanceStartsOver() {
        finished();
        info.fails = true;
        for (int i = 0; i < 5; i++) {
            round();
        }
        info.fails = false;
        info.gone = true;
        round();
        assertThat(f.recording().isDeleted()).as("실패는 세지 않는다").isFalse();
        info.gone = false;
        round();
        info.gone = true;
        round();
        assertThat(f.recording().isDeleted()).as("다시 확인되면 처음부터 센다").isFalse();
        start();
        round();
        assertThat(f.recording().isDeleted()).as("재시작하면 처음부터 센다").isFalse();
        round();
        assertThat(f.recording().isDeleted()).isTrue();
    }

    // ---- 삭제·만료된 녹화의 늦은 파일(RC-T087) ----

    /** 로컬 정리만 마쳤거나(Storage 장애) 전체 정리를 마친 뒤에 나타난 파일도 10분 대사가 찾아 지우게 한다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLateFileOfADeletedRecordingIsRemovedByTheNextRounds(boolean purged) {
        finished();
        purges.delete(f.recording().getId());
        purge.purgeFiles();
        assertThat(f.files.content).isEmpty();
        assertThat(f.recording().getLocalPurgedAt()).isNotNull();
        if (purged) {
            assertThat(purges.finish(f.recording().getId())).isTrue();
        }

        String late = f.writeFile(BOOT.plusSeconds(30), 10);
        round();
        purge.purgeFiles();
        assertThat(f.files.content).as("쓰는 중일 수 있다").containsKey(late);
        f.clock.advance(Duration.ofSeconds(30));
        purge.purgeFiles();

        assertThat(f.files.content).isEmpty();
        assertThat(f.recording().getLocalPurgedAt()).isNotNull();
        assertThat(f.recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(f.recording().isOpen()).as("수집을 다시 열지 않는다").isFalse();
    }

    @Test
    void anExpiredRecordingIsPurgedOnceItsEndTimeIsFilled() {
        finished();
        f.clock.advance(Duration.ofDays(31));
        purge.purgeFiles();
        assertThat(f.files.content).as("종료 시각을 모른다").isNotEmpty();
        round();
        assertThat(f.recording().getBroadcastEndedAt()).isEqualTo(BOOT.plusSeconds(60));
        purge.purgeFiles();
        assertThat(f.files.content).isEmpty();

        String late = f.writeFile(BOOT.plusSeconds(30), 10);
        round();
        purge.purgeFiles();
        f.clock.advance(Duration.ofSeconds(30));
        purge.purgeFiles();
        assertThat(f.files.content).doesNotContainKey(late);
        assertThat(f.recording().isDeleted()).as("만료는 삭제가 아니다").isFalse();
    }

    // ---- 녹화 행이 없는 파일(RC-T089) ----

    @Test
    void filesOfAnExpiredBroadcastWithoutARecordingAreDeletedOnceQuiet() {
        String file = f.writeFile(BOOT, 10);
        f.clock.advance(Duration.ofDays(30).plusSeconds(60));
        service.tick();
        assertThat(f.files.content).containsKey(file);
        round();
        assertThat(f.files.content).isEmpty();
        assertThat(f.recordings.rows).isEmpty();
    }

    @Test
    void filesOfALiveOrUnknownBroadcastWithoutARecordingAreKept() {
        end(BROADCAST, PATH, BOOT, null);
        String live = f.writeFile(BOOT, 10);
        String unknown = f.writeFile("9".repeat(32), BOOT, 10);
        f.clock.advance(Duration.ofDays(40));
        for (int i = 0; i < 4; i++) {
            round();
        }
        assertThat(f.files.content).containsKeys(live, unknown);
    }

    @Test
    void filesAreKeptWhileTheBroadcastLookupFails() {
        String file = f.writeFile(BOOT, 10);
        f.clock.advance(Duration.ofDays(40));
        info.fails = true;
        for (int i = 0; i < 4; i++) {
            round();
        }
        assertThat(f.files.content).containsKey(file);
        info.fails = false;
        round();
        round();
        assertThat(f.files.content).isEmpty();
    }
}
