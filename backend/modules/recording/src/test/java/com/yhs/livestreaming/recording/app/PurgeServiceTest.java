package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** 물리 정리의 순서와 실패 처리(RC-T036·RC-T037·RC-T087·RC-T092). */
class PurgeServiceTest {

    private static final Instant OLD = Instant.parse("2026-12-01T00:00:00Z");

    private final RecordingFixture.FakeFiles files = new RecordingFixture.FakeFiles();
    private final FakeStorage storage = new FakeStorage();
    private final PurgeStore store = mock(PurgeStore.class);
    private final UploadStore uploads = mock(UploadStore.class);
    private final RecordingRepository recordings = mock(RecordingRepository.class);
    /** 로컬 파일이 남은 녹화와 객체가 남은 녹화. */
    private final Map<Long, PurgeTarget> local = new LinkedHashMap<>();
    private final Map<Long, PurgeTarget> objects = new LinkedHashMap<>();
    private final Map<Long, Set<String>> keys = new HashMap<>();
    private final List<Long> finished = new ArrayList<>();
    private final List<Long> failed = new ArrayList<>();
    private long now;
    private PurgeService service;

    private static final class FakeStorage implements ReplayStorage {
        private final Set<String> objects = new TreeSet<>();
        private final Set<String> undeletable = new HashSet<>();
        private final Set<String> temporary = new HashSet<>();
        private final Set<String> refused = new HashSet<>();
        private final List<String> calls = new ArrayList<>();
        private Reason access;
        private Runnable onDelete = () -> { };

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public void checkAccess() throws UploadException {
            if (access != null) {
                throw new UploadException(access, "test");
            }
        }

        @Override
        public Optional<StoredObject> find(String key) throws UploadException {
            calls.add("find " + key);
            if (temporary.contains(key)) {
                throw new UploadException(Reason.TEMPORARY, "test");
            }
            return objects.contains(key) ? Optional.of(new StoredObject(1, "e")) : Optional.empty();
        }

        @Override
        public StoredObject upload(String key, InputStream content, long size, String sha256, BooleanSupplier cancelled) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(String key) throws UploadException {
            calls.add("delete " + key);
            if (refused.contains(key)) {
                throw new UploadException(Reason.MISCONFIGURED, "test");
            }
            onDelete.run();
            if (!undeletable.contains(key)) {
                objects.remove(key);
            }
        }

        @Override
        public List<ListedObject> list() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int abortUnfinished() {
            throw new UnsupportedOperationException();
        }
    }

    @BeforeEach
    void setUp() {
        when(store.findLocalTargets()).thenAnswer(call -> List.copyOf(local.values()));
        when(store.findObjectTargets()).thenAnswer(call -> List.copyOf(objects.values()));
        when(store.markLocalPurged(anyLong())).thenAnswer(call -> {
            PurgeTarget done = local.remove(call.<Long>getArgument(0));
            objects.put(done.recordingId(), done);
            return true;
        });
        when(store.prepareObjects(anyLong())).thenAnswer(call -> Set.copyOf(keys.getOrDefault(
                call.<Long>getArgument(0), Set.of())));
        when(store.finish(anyLong())).thenAnswer(call -> {
            long id = call.getArgument(0);
            if (!keys.getOrDefault(id, Set.of()).isEmpty()) {
                return false;
            }
            finished.add(id);
            objects.remove(id);
            return true;
        });
        org.mockito.Mockito.doAnswer(call -> {
            failed.add(call.getArgument(0));
            local.remove(call.<Long>getArgument(0));
            return null;
        }).when(store).localFailed(anyLong());
        org.mockito.Mockito.doAnswer(call -> {
            failed.add(call.getArgument(0));
            objects.remove(call.<Long>getArgument(0));
            return null;
        }).when(store).objectsFailed(anyLong());
        org.mockito.Mockito.doAnswer(call -> {
            keys.values().forEach(set -> set.remove(call.<String>getArgument(0)));
            return null;
        }).when(uploads).markObjectDeleted(anyString());
        service = new PurgeService(store, uploads, recordings, files, storage, () -> now);
    }

    private static String path(long id) {
        return "%032d".formatted(id);
    }

    private PurgeTarget deleted(long id) {
        PurgeTarget target = new PurgeTarget(id, path(id));
        local.put(id, target);
        return target;
    }

    private String file(long id, int second) {
        String relative = "live/" + path(id) + "/2026-12-01_00-00-%02d-000000_Z.mp4".formatted(second);
        files.put(relative, 10, OLD);
        return relative;
    }

    private void closed(long id, String... paths) {
        List<RecordingSegment> segments = new ArrayList<>();
        for (String relative : paths) {
            RecordingSegment segment = RecordingSegment.open(id, RecordingFile.fromName(path(id),
                    relative.substring(relative.lastIndexOf('/') + 1)).orElseThrow(), false, false);
            segment.close(CloseEvidence.HOOK, null, 10, OLD, OLD);
            segments.add(segment);
        }
        when(recordings.findSegments(id)).thenReturn(segments);
    }

    private String object(long id) {
        String key = "recordings/" + path(id) + "/a.mp4";
        storage.objects.add(key);
        keys.computeIfAbsent(id, unused -> new TreeSet<>()).add(key);
        objects.put(id, new PurgeTarget(id, path(id)));
        return key;
    }

    private void pass(Duration duration) {
        now += duration.toNanos();
    }

    // ---- 로컬 파일(RC-T087) ----

    @Test
    void deletesEveryFileOfTheFolderAndTheMergedResult() {
        deleted(1);
        closed(1, file(1, 1), file(1, 2));
        String merged = "processed/" + path(1) + "/t.mp4";
        files.put(merged, 5, OLD);
        when(uploads.findLocalResult(1)).thenReturn(Optional.of(merged));
        String other = file(2, 1);

        service.purgeFiles();

        assertThat(files.content.keySet()).containsExactly(other);
        verify(store).markLocalPurged(1);
    }

    /** 등록하지 않았거나 마감하지 않은 파일은 30초 동안 그대로인 것을 봐야 지운다. */
    @Test
    void aFileThatMayStillBeWrittenIsKeptUntilItIsQuiet() {
        deleted(1);
        String late = file(1, 1);
        service.purgeFiles();
        pass(Duration.ofSeconds(20));
        files.put(late, 20, OLD.plusSeconds(1));
        service.purgeFiles();
        pass(Duration.ofSeconds(29));
        service.purgeFiles();
        assertThat(files.content).containsKey(late);
        verify(store, never()).markLocalPurged(1);
        assertThat(failed).as("기다리는 것은 실패가 아니다").isEmpty();

        pass(Duration.ofSeconds(1));
        service.purgeFiles();
        assertThat(files.content).isEmpty();
        verify(store).markLocalPurged(1);
    }

    @Test
    void aFileThatChangedAfterItsClosingIsTreatedAsUnfinished() {
        deleted(1);
        String changed = file(1, 1);
        closed(1, changed);
        files.put(changed, 11, OLD);
        service.purgeFiles();
        assertThat(files.content).containsKey(changed);
        pass(Duration.ofSeconds(30));
        service.purgeFiles();
        assertThat(files.content).isEmpty();
    }

    @Test
    void anUnreadableFolderOrAnUndeletableFileFailsAndTheNextRecordingGoesOn() {
        deleted(1);
        files.unreadableFolders.add(path(1));
        deleted(2);
        String stuck = file(2, 1);
        closed(2, stuck);
        files.rejected.add(stuck);
        deleted(3);
        closed(3, file(3, 1));

        service.purgeFiles();

        assertThat(failed).containsExactly(1L, 2L);
        verify(store).markLocalPurged(3);
    }

    @Test
    void aDatabaseFailureOfOneRecordingDoesNotStopTheOthersOrEscape() {
        deleted(1);
        deleted(2);
        when(recordings.findSegments(1)).thenThrow(new DataAccessResourceFailureException("test"));
        service.purgeFiles();
        assertThat(failed).containsExactly(1L);
        verify(store).markLocalPurged(2);

        when(store.findLocalTargets()).thenThrow(new DataAccessResourceFailureException("test"));
        service.purgeFiles();
    }

    // ---- 객체(RC-T036·RC-T037) ----

    @Test
    void confirmsThatTheObjectIsGoneBeforeFinishing() throws Exception {
        String key = object(1);
        service.purgeObjects();
        assertThat(storage.calls).containsExactly("find " + key, "delete " + key, "find " + key);
        assertThat(finished).containsExactly(1L);
    }

    @Test
    void anObjectThatIsAlreadyGoneIsRecordedAsGone() throws Exception {
        storage.objects.remove(object(1));
        service.purgeObjects();
        assertThat(storage.calls).hasSize(1);
        assertThat(finished).containsExactly(1L);
    }

    @Test
    void anObjectThatStaysAfterItsDeletionIsAFailure() throws Exception {
        storage.undeletable.add(object(1));
        object(2);
        service.purgeObjects();
        assertThat(failed).containsExactly(1L);
        assertThat(finished).containsExactly(2L);
        verify(store, never()).finish(1);
    }

    /** 장애면 그 차례를 끝낸다. 아직 시도하지 않은 녹화의 실패를 세지 않는다. */
    @Test
    void aTemporaryFailureEndsTheTurnAndCountsOnlyTheTriedOne() throws Exception {
        storage.temporary.add(object(1));
        object(2);
        service.purgeObjects();
        assertThat(failed).containsExactly(1L);
        assertThat(finished).isEmpty();
        service.purgeObjects();
        assertThat(finished).as("실패한 녹화가 다른 녹화를 막지 않는다").containsExactly(2L);
    }

    /** 접근은 되는데 그 객체의 삭제만 거절됐다. 업로드와 다른 녹화의 정리를 막지 않는다. */
    @Test
    void aRefusedDeletionIsAFailureOfThatRecordingOnly() throws Exception {
        storage.refused.add(object(1));
        object(2);
        service.purgeObjects();
        assertThat(failed).containsExactly(1L);
        service.purgeObjects();
        assertThat(finished).containsExactly(2L);
    }

    /** 버킷이 없어도 "객체가 없다"고 답한다. 설정 오류를 지운 것으로 보지 않는다. */
    @Test
    void aMisconfiguredStorageStopsEverythingWithoutCountingFailures() {
        storage.objects.remove(object(1));
        storage.access = Reason.MISCONFIGURED;
        assertThatThrownBy(service::purgeObjects).isInstanceOf(UploadException.class);
        assertThat(failed).isEmpty();
        assertThat(finished).isEmpty();
    }

    @Test
    void doesNotAskTheStorageWithoutTargets() throws Exception {
        storage.access = Reason.MISCONFIGURED;
        service.purgeObjects();
        assertThat(storage.calls).isEmpty();
    }

    // ---- 한 차례의 양(RC-T092) ----

    @Test
    void oneTurnIsLimitedToTwentyRecordings() throws Exception {
        for (long id = 1; id <= 45; id++) {
            object(id);
            deleted(100 + id);
        }
        service.purgeObjects();
        assertThat(finished).hasSize(20);
        service.purgeFiles();
        verify(store, times(20)).markLocalPurged(anyLong());
    }

    @Test
    void oneTurnStartsNothingNewAfterAMinute() throws Exception {
        for (long id = 1; id <= 5; id++) {
            object(id);
        }
        storage.onDelete = () -> pass(Duration.ofSeconds(31));
        service.purgeObjects();
        assertThat(finished).hasSize(2);
    }

    /** 계속 자라는 파일이 있는 녹화가 한 차례를 다 차지하지 않는다. */
    @Test
    void waitingRecordingsDoNotUseUpTheTurn() {
        for (long id = 1; id <= 20; id++) {
            deleted(id);
            file(id, 1);
        }
        deleted(21);
        closed(21, file(21, 1));
        service.purgeFiles();
        service.purgeFiles();
        verify(store).markLocalPurged(21);
    }

    @Test
    void stopsBetweenRecordings() throws Exception {
        object(1);
        object(2);
        storage.onDelete = service::stop;
        service.purgeObjects();
        assertThat(finished).containsExactly(1L);
        deleted(3);
        service.purgeFiles();
        verify(store, never()).markLocalPurged(3);
    }
}
