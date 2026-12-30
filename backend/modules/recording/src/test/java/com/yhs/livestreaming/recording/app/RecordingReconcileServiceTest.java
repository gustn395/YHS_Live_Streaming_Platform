package com.yhs.livestreaming.recording.app;

import static com.yhs.livestreaming.recording.app.RecordingFixture.BOOT;
import static com.yhs.livestreaming.recording.app.RecordingFixture.BROADCAST;
import static com.yhs.livestreaming.recording.app.RecordingFixture.PATH;
import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataAccessResourceFailureException;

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

        @Override
        public Optional<BroadcastOverview> findOverview(long broadcastId) {
            return Optional.ofNullable(started.get(broadcastId))
                    .map(row -> new BroadcastOverview(broadcastId, "t", row.startedAt(), row.endedAt()));
        }

        @Override
        public List<BroadcastOverview> findOverviews(Collection<Long> broadcastIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<StartedBroadcast> findStartedBroadcasts(Instant after, long afterId, Instant before, int limit) {
            queries.add(new Instant[] {after, before});
            if (fails) {
                throw new DataAccessResourceFailureException("test");
            }
            return started.values().stream().filter(row -> row.startedAt().isBefore(before)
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

    private final FakeMembers members = new FakeMembers();

    @BeforeEach
    void setUp() {
        end(BROADCAST, PATH, BOOT, BOOT.plusSeconds(60));
        start();
    }

    private void start() {
        service = new RecordingReconcileService(info, f.new Broadcasts(),
                new ReplayEligibility(info, members, f.clock), f.files, f.recordings, f.store, f.inspection, ledger,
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

    /** 30일이 지나면 다시 처리하지 않는다. 남은 파일은 RC-BE-08이 맡는다. */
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
}
