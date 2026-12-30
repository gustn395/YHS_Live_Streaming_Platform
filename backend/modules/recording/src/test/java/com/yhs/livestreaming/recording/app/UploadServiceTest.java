package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.recording.app.UploadException.Reason;
import com.yhs.livestreaming.recording.app.UploadStore.Publication;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.MultipartDigest;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.out.LocalRecordingFiles;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

/** 업로드·공개·정리의 순서와 실패 처리(RC-T018~RC-T021·RC-T062~RC-T064·RC-T066). 파일은 실제 폴더를 쓴다. */
@ExtendWith(OutputCaptureExtension.class)
class UploadServiceTest {

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final String CONTENT = "merged video";

    @TempDir
    Path root;

    private final UploadStore store = mock(UploadStore.class);
    private final FakeStorage storage = new FakeStorage();
    private final PurgeService purge = mock(PurgeService.class);
    private final List<UploadJob> uploadable = new ArrayList<>();
    private final List<UploadJob> uncleaned = new ArrayList<>();
    private final List<UploadJob> publishedJobs = new ArrayList<>();
    private long now;
    private UploadService service;

    /** 요청을 기록하고, 정한 실패를 요청 이름별로 한 번씩 낸다. */
    private static final class FakeStorage implements ReplayStorage {
        private final Map<String, StoredObject> objects = new HashMap<>();
        private final List<String> calls = new ArrayList<>();
        private final Map<String, Reason> failures = new HashMap<>();
        /** 확인할 때마다 일시 장애가 나는 객체. */
        private final Set<String> unreachable = new HashSet<>();
        /** 올리는 동안 로컬 결과를 읽지 못하는 객체. */
        private final Set<String> unreadable = new HashSet<>();
        private boolean configured = true;
        private int lists;
        private Runnable duringUpload = () -> { };
        /** 완성한 뒤 응답을 잃는지. */
        private boolean losesCompletion;
        /** Storage가 저장한 내용이 달라졌는지. */
        private boolean corrupts;

        private void called(String call) throws UploadException {
            calls.add(call);
            Reason failure = failures.get(call);
            if (failure != null) {
                throw new UploadException(failure, "test");
            }
        }

        @Override
        public boolean isConfigured() {
            return configured;
        }

        @Override
        public void checkAccess() throws UploadException {
            called("check");
        }

        @Override
        public Optional<StoredObject> find(String key) throws UploadException {
            called("find");
            if (unreachable.contains(key)) {
                throw new UploadException(Reason.TEMPORARY, "test");
            }
            return Optional.ofNullable(objects.get(key));
        }

        @Override
        public StoredObject upload(String key, InputStream content, long size, String sha256, BooleanSupplier cancelled)
                throws UploadException {
            called("upload");
            duringUpload.run();
            if (unreadable.contains(key)) {
                throw new UploadException(Reason.UNREADABLE, "test");
            }
            if (cancelled.getAsBoolean()) {
                throw new UploadException(Reason.CANCELLED, "test");
            }
            byte[] bytes;
            try {
                bytes = content.readAllBytes();
            } catch (IOException ex) {
                throw new UploadException(Reason.UNREADABLE, "test", ex);
            }
            StoredObject object = objectOf(bytes);
            if (bytes.length != size || !UploadServiceTest.sha256(bytes).equals(sha256)) {
                throw new UploadException(Reason.CHANGED, "test");
            }
            objects.put(key, corrupts ? new StoredObject(size, "corrupted-1") : object);
            if (losesCompletion) {
                throw new UploadException(Reason.TEMPORARY, "test");
            }
            return object;
        }

        @Override
        public void delete(String key) throws UploadException {
            called("delete");
            objects.remove(key);
        }

        /** 하루 한 번뿐이라 요청 순서를 보는 테스트가 헷갈리지 않게 {@code calls}에는 적지 않는다. */
        @Override
        public List<ListedObject> list() throws UploadException {
            lists++;
            if (failures.containsKey("list")) {
                throw new UploadException(failures.get("list"), "test");
            }
            return objects.entrySet().stream().map(e -> new ListedObject(e.getKey(), e.getValue(), Instant.EPOCH))
                    .toList();
        }

        @Override
        public int abortUnfinished() throws UploadException {
            called("sweep");
            return 0;
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static StoredObject objectOf(byte[] bytes) {
        MultipartDigest digest = new MultipartDigest();
        digest.add(bytes, bytes.length);
        return new StoredObject(bytes.length, digest.etag());
    }

    @BeforeEach
    void setUp() {
        when(store.findUploadable()).thenAnswer(call -> List.copyOf(uploadable));
        when(store.findUncleaned()).thenAnswer(call -> List.copyOf(uncleaned));
        when(store.findPublished()).thenAnswer(call -> List.copyOf(publishedJobs));
        when(store.isWanted(any())).thenReturn(true);
        when(store.startCleaning(any())).thenReturn(Optional.of(List.of()));
        when(store.publish(any(), anyString())).thenAnswer(call -> {
            uploadable.remove(call.<UploadJob>getArgument(0));
            return Publication.PUBLISHED;
        });
        when(store.fail(any(), anyLong())).thenAnswer(call -> uploadable.remove(call.<UploadJob>getArgument(0)));
        start();
    }

    /** Backend를 다시 띄운다. DB·Storage·파일은 남는다. */
    private void start() {
        LocalRecordingFiles files = new LocalRecordingFiles(new RecordingProperties(RecordingPropertiesTest.HOOK,
                RecordingPropertiesTest.STREAMING, RecordingPropertiesTest.API, root, null, null, null, null, null,
                null, null, null));
        service = new UploadService(store, storage, files, purge, () -> now);
    }

    private void pass(Duration duration) {
        now += duration.toNanos();
    }

    private Path write(String relative, String content) throws IOException {
        Path path = root.resolve(relative);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, content);
    }

    private static Instant modifiedAt(Path path) throws IOException {
        return Files.getLastModifiedTime(path).toInstant().truncatedTo(ChronoUnit.MICROS);
    }

    private UploadJob job(long id) throws IOException {
        String token = UUID.randomUUID().toString();
        String relative = "processed/" + HEX + "/" + token + ".mp4";
        Path path = write(relative, CONTENT);
        UploadJob job = new UploadJob(id, id, 20, HEX, token, relative, CONTENT.length(),
                sha256(CONTENT.getBytes(StandardCharsets.US_ASCII)), modifiedAt(path), null);
        uploadable.add(job);
        return job;
    }

    private RecordingSegment segment(int second) throws IOException {
        RecordingFile file = RecordingFile.fromName(HEX, "2026-12-29_00-00-%02d-000000_Z.mp4".formatted(second))
                .orElseThrow();
        Path path = write(file.relativePath(), "original " + second);
        RecordingSegment segment = RecordingSegment.open(1, file, false, false);
        segment.close(CloseEvidence.HOOK, null, Files.size(path), modifiedAt(path), Instant.EPOCH);
        return segment;
    }

    private boolean exists(String relative) {
        return Files.exists(root.resolve(relative));
    }

    // ---- 정상 흐름 ----

    @Test
    void uploadsVerifiesPublishesAndThenCleans() throws Exception {
        UploadJob job = job(1);
        RecordingSegment original = segment(1);
        when(store.startCleaning(any())).thenReturn(Optional.of(List.of(original)));

        service.tick();

        assertThat(storage.calls).as("시작 때 미완료 정리, 있는지 확인, 업로드, 올린 객체 확인, 지우기 전 확인")
                .containsExactly("sweep", "find", "upload", "find", "find");
        verify(store).publish(job, objectOf(CONTENT.getBytes(StandardCharsets.US_ASCII)).etag());
        assertThat(exists(job.relativePath())).isFalse();
        assertThat(exists(original.getRelativePath())).isFalse();
        verify(store).markCleaned(any());
    }

    @Test
    void doesNothingWithoutConfiguration() throws Exception {
        job(1);
        storage.configured = false;
        service.tick();
        assertThat(storage.calls).isEmpty();
        verify(store, never()).findUploadable();
    }

    @Test
    void skipsBroadcastsThatAreDeletedOrExpired() throws Exception {
        UploadJob gone = job(1);
        UploadJob wanted = job(2);
        when(store.isWanted(gone)).thenReturn(false);
        service.tick();
        verify(store, never()).publish(eq(gone), anyString());
        verify(store).publish(eq(wanted), anyString());
        assertThat(exists(gone.relativePath())).as("지운 녹화의 파일은 물리 정리가 지운다").isTrue();
    }

    // ---- 로컬 결과 검증 ----

    @Test
    void aMissingOrChangedLocalResultFailsWithoutAnObject() throws Exception {
        UploadJob missing = job(1);
        Files.delete(root.resolve(missing.relativePath()));
        UploadJob changed = job(2);
        write(changed.relativePath(), "MERGED VIDEO");
        UploadJob longer = job(3);
        write(longer.relativePath(), CONTENT + "!");

        service.tick();

        verify(store).fail(eq(missing), anyLong());
        verify(store).fail(eq(changed), anyLong());
        verify(store).fail(eq(longer), anyLong());
        verify(store, never()).publish(any(), anyString());
        assertThat(storage.objects).isEmpty();
        assertThat(exists(changed.relativePath())).as("실패한 녹화의 파일은 남긴다").isTrue();
    }

    @Test
    void aResultChangedDuringTheUploadIsNotPublished() throws Exception {
        UploadJob job = job(1);
        storage.duringUpload = () -> {
            try {
                write(job.relativePath(), "MERGED VIDEO");
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        };
        service.tick();
        verify(store).fail(eq(job), anyLong());
        verify(store, never()).publish(any(), anyString());
    }

    /** RC-BE-04로 되돌린 기간에 만든 결과(④ 조건 3). 업로드하지 않고 RC-BE-06의 재처리 대상으로 남긴다. */
    @Test
    void aResultWithoutAHashIsRefusedOnceAndKept() throws Exception {
        UploadJob made = job(1);
        uploadable.clear();
        UploadJob old = new UploadJob(1, 1, 20, HEX, made.token(), made.relativePath(), made.sizeBytes(), null, null, null);
        uploadable.add(old);

        service.tick();
        pass(Duration.ofMinutes(1));
        service.tick();

        verify(store, times(1)).fail(eq(old), anyLong());
        assertThat(storage.calls).containsExactly("sweep");
        assertThat(exists(made.relativePath())).isTrue();
    }

    // ---- 이미 있는 객체 ----

    @Test
    void reusesTheObjectAfterTheCompletionResponseWasLost() throws Exception {
        UploadJob job = job(1);
        storage.losesCompletion = true;
        service.tick();
        verify(store, never()).publish(any(), anyString());

        storage.losesCompletion = false;
        pass(Duration.ofMinutes(1));
        service.tick();

        assertThat(storage.calls.stream().filter("upload"::equals)).as("다시 올리지 않는다").hasSize(1);
        verify(store).publish(eq(job), anyString());
        assertThat(storage.objects).hasSize(1);
    }

    /** 객체가 맞더라도 로컬 결과가 검증 때와 다르면 공개하지 않는다. */
    @Test
    void reuseStillRequiresTheLocalResultToMatchItsHash() throws Exception {
        UploadJob job = job(1);
        storage.objects.put(job.objectKey(), objectOf(CONTENT.getBytes(StandardCharsets.US_ASCII)));
        write(job.relativePath(), "MERGED VIDEO");

        service.tick();

        verify(store).fail(eq(job), anyLong());
        verify(store, never()).publish(any(), anyString());
        assertThat(storage.objects).as("다른 객체를 지우지 않는다").hasSize(1);
    }

    @Test
    void aDifferentObjectWithTheSameNameIsNeitherOverwrittenNorDeleted() throws Exception {
        UploadJob job = job(1);
        StoredObject other = objectOf("other object".getBytes(StandardCharsets.US_ASCII));
        storage.objects.put(job.objectKey(), other);

        service.tick();

        verify(store).fail(eq(job), anyLong());
        assertThat(storage.objects).containsValue(other);
        assertThat(storage.calls).doesNotContain("upload", "delete");
    }

    @Test
    void anObjectStoredDifferentlyIsNotPublished() throws Exception {
        UploadJob job = job(1);
        storage.corrupts = true;
        service.tick();
        verify(store).fail(eq(job), anyLong());
        verify(store, never()).publish(any(), anyString());
        assertThat(exists(job.relativePath())).isTrue();
    }

    // ---- DB 반영이 실패하거나 불확실할 때 ----

    @Test
    void keepsEverythingWhenTheDatabaseFailsAndPublishesTheSameObjectLater() throws Exception {
        UploadJob job = job(1);
        when(store.publish(any(), anyString())).thenThrow(new DataAccessResourceFailureException("db"))
                .thenReturn(Publication.PUBLISHED);
        when(store.settle(job)).thenReturn(Publication.PENDING);

        service.tick();
        assertThat(exists(job.relativePath())).isTrue();
        assertThat(storage.objects).hasSize(1);

        pass(Duration.ofMinutes(1));
        service.tick();
        assertThat(storage.calls.stream().filter("upload"::equals)).hasSize(1);
        verify(store, times(2)).publish(eq(job), anyString());
        assertThat(storage.calls).doesNotContain("delete");
    }

    /** 커밋됐는지조차 확인하지 못했으면 지우지 않고, 다시 읽은 DB가 공개로 나올 때 정리한다. */
    @Test
    void keepsTheLocalFileUntilTheCommitIsConfirmed() throws Exception {
        UploadJob job = job(1);
        when(store.publish(any(), anyString())).thenThrow(new DataAccessResourceFailureException("db"));
        when(store.settle(job)).thenThrow(new DataAccessResourceFailureException("db"));
        service.tick();
        assertThat(exists(job.relativePath())).isTrue();
        assertThat(storage.objects).hasSize(1);
        assertThat(storage.calls).doesNotContain("delete");

        // 실제로는 커밋됐다
        uploadable.clear();
        uncleaned.add(published(job));
        start();
        service.tick();
        assertThat(exists(job.relativePath())).isFalse();
        verify(store).markCleaned(any());
    }

    @Test
    void cleansWhenTheLostCommitTurnsOutToBeDone() throws Exception {
        UploadJob job = job(1);
        when(store.publish(any(), anyString())).thenThrow(new DataAccessResourceFailureException("db"));
        when(store.settle(job)).thenAnswer(call -> {
            uploadable.clear();
            return Publication.PUBLISHED;
        });
        service.tick();
        assertThat(exists(job.relativePath())).isFalse();
    }

    @Test
    void deletesOnlyAnObjectMadeInThisRunWhenItIsCertainlyUnused() throws Exception {
        UploadJob job = job(1);
        when(store.publish(any(), anyString())).thenAnswer(call -> {
            uploadable.clear();
            return Publication.UNUSED;
        });
        service.tick();
        assertThat(storage.objects).isEmpty();
        assertThat(exists(job.relativePath())).as("무효가 된 결과의 파일은 RC-BE-06이 정리한다").isTrue();
    }

    @Test
    void neverDeletesAReusedObjectImmediately() throws Exception {
        UploadJob job = job(1);
        storage.objects.put(job.objectKey(), objectOf(CONTENT.getBytes(StandardCharsets.US_ASCII)));
        when(store.publish(any(), anyString())).thenAnswer(call -> {
            uploadable.clear();
            return Publication.UNUSED;
        });
        service.tick();
        assertThat(storage.objects).hasSize(1);
        assertThat(storage.calls).doesNotContain("delete");
    }

    // ---- 재시도와 설정 오류 ----

    @Test
    void waitsLongerAfterEachTemporaryFailureUpToThirtyMinutes() throws Exception {
        job(1);
        storage.failures.put("upload", Reason.TEMPORARY);
        List<Integer> waits = new ArrayList<>();
        int minutes = 0;
        service.tick();
        for (int minute = 1; minute <= 100 && waits.size() < 7; minute++) {
            int before = storage.calls.size();
            pass(Duration.ofMinutes(1));
            service.tick();
            if (storage.calls.size() > before) {
                waits.add(minute - minutes);
                minutes = minute;
            }
        }
        assertThat(waits).containsExactly(1, 2, 4, 8, 16, 30, 30);
        verify(store, never()).fail(any(), anyLong());
    }

    @Test
    void retriesAtOnceAfterARestart() throws Exception {
        UploadJob job = job(1);
        storage.failures.put("upload", Reason.TEMPORARY);
        service.tick();
        storage.failures.clear();
        start();
        service.tick();
        verify(store).publish(eq(job), anyString());
    }

    /** 하나가 계속 실패해도 뒤의 녹화가 막히지 않는다. */
    @Test
    void aFileThatKeepsFailingDoesNotBlockTheOthers() throws Exception {
        UploadJob bad = job(1);
        UploadJob good = job(2);
        storage.duringUpload = () -> storage.failures.remove("upload");
        storage.failures.put("upload", Reason.TEMPORARY);
        service.tick();
        verify(store, never()).publish(any(), anyString());

        storage.failures.clear();
        List<UploadJob> order = new ArrayList<>();
        when(store.publish(any(), anyString())).thenAnswer(call -> {
            order.add(call.getArgument(0));
            uploadable.remove(call.<UploadJob>getArgument(0));
            return Publication.PUBLISHED;
        });
        pass(Duration.ofMinutes(1));
        service.tick();
        assertThat(order).containsExactly(good, bad);
    }

    @Test
    void misconfigurationStopsEverythingAndIsCheckedWithOneRequest() throws Exception {
        job(1);
        job(2);
        storage.failures.put("sweep", Reason.MISCONFIGURED);
        storage.failures.put("check", Reason.MISCONFIGURED);
        service.tick();
        assertThat(storage.calls).containsExactly("sweep");

        storage.calls.clear();
        for (int minute = 0; minute < 61; minute++) {
            pass(Duration.ofMinutes(1));
            service.tick();
        }
        assertThat(storage.calls).as("30분마다 한 번").containsExactly("check", "check");

        storage.failures.clear();
        pass(Duration.ofMinutes(30));
        service.tick();
        assertThat(storage.objects).as("고치면 재기동하지 않아도 다시 올린다").hasSize(2);
    }

    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"TEMPORARY", "MISCONFIGURED", "EXISTS"})
    void aStorageFailureIsNeverARecordingFailure(Reason reason) throws Exception {
        UploadJob job = job(1);
        storage.failures.put("upload", reason);
        service.tick();
        verify(store, never()).fail(any(), anyLong());
        assertThat(exists(job.relativePath())).isTrue();
    }

    // ---- 로컬 정리 ----

    private UploadJob published(UploadJob job) {
        StoredObject object = objectOf(CONTENT.getBytes(StandardCharsets.US_ASCII));
        storage.objects.put(job.objectKey(), object);
        return new UploadJob(job.recordingId(), job.broadcastId(), job.ownerId(), job.streamPathId(), job.token(), job.relativePath(),
                job.sizeBytes(), job.sha256(), job.fileModifiedAt(), object.etag());
    }

    /** 공개 직후 종료됐거나 일부만 지운 뒤 다시 시작했다. */
    @Test
    void resumesCleaningAfterARestart() throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        RecordingSegment first = segment(1);
        RecordingSegment second = segment(2);
        when(store.startCleaning(job)).thenReturn(Optional.of(List.of(first, second)));
        Files.delete(root.resolve(job.relativePath()));
        Files.delete(root.resolve(first.getRelativePath()));

        service.tick();

        assertThat(exists(second.getRelativePath())).isFalse();
        verify(store).markCleaned(job);
    }

    /** 앞 녹화를 처리하는 사이 보류됐다. 한 번 읽은 목록만 믿고 지우지 않는다. */
    @Test
    void deletesNothingWithoutTheRightToClean() throws Exception {
        UploadJob withheld = published(job(1));
        UploadJob fine = published(job(2));
        uploadable.clear();
        uncleaned.addAll(List.of(withheld, fine));
        when(store.startCleaning(withheld)).thenReturn(Optional.empty());

        service.tick();

        assertThat(exists(withheld.relativePath())).isTrue();
        verify(store, never()).markCleaned(withheld);
        assertThat(exists(fine.relativePath())).isFalse();
    }

    /** 권한을 저장했는지 모르면 지우지 않고 나중에 DB를 다시 본다. */
    @Test
    void deletesNothingWhenTheRightToCleanIsUncertain() throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        when(store.startCleaning(job)).thenThrow(new DataAccessResourceFailureException("commit"))
                .thenReturn(Optional.of(List.of()));

        service.tick();
        assertThat(exists(job.relativePath())).isTrue();

        pass(Duration.ofMinutes(10));
        service.tick();
        assertThat(exists(job.relativePath())).isFalse();
        verify(store).markCleaned(job);
    }

    /** 객체를 확인하지 못했거나 다르면 권한부터 얻지 않는다. 그래야 그 사이의 보류가 파일을 지킨다. */
    @Test
    void asksForTheRightOnlyAfterTheObjectIsConfirmed() throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        storage.objects.put(job.objectKey(), new StoredObject(job.sizeBytes(), "other-1"));
        service.tick();
        verify(store, never()).startCleaning(any());
    }

    /** 정리 권한을 얻은 뒤 보류됐는데 객체가 없다. 되살리지 않는 녹화라 파일을 남기고 한 번만 알린다(RC-D068 (6)). */
    @Test
    void warnsOnceWhenTheObjectOfAnUnrestorableRecordingIsMissing(CapturedOutput output) throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        storage.objects.remove(job.objectKey());
        when(store.isRestorable(job)).thenReturn(false);

        service.tick();
        pass(Duration.ofMinutes(10));
        service.tick();

        assertThat(exists(job.relativePath())).isTrue();
        verify(store, never()).startCleaning(any());
        assertThat(output.getAll().split("객체가 없고 되살릴 수 없는 녹화라", -1)).hasSize(2);
    }

    /** 후처리 검증 뒤에 바뀐 원본은 지우지 않는다(④ 요청 회귀 테스트). */
    @Test
    void keepsAnOriginalThatChangedAfterItWasVerified() throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        RecordingSegment changed = segment(1);
        RecordingSegment same = segment(2);
        when(store.startCleaning(job)).thenReturn(Optional.of(List.of(changed, same)));
        write(changed.getRelativePath(), "original 1 and more");

        service.tick();

        assertThat(Files.readString(root.resolve(changed.getRelativePath()))).isEqualTo("original 1 and more");
        assertThat(exists(same.getRelativePath())).isFalse();
        verify(store).markCleaned(job);
    }

    @Test
    void keepsLocalFilesWhenTheObjectIsDifferent() throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        storage.objects.put(job.objectKey(), new StoredObject(job.sizeBytes(), "other-1"));
        service.tick();
        assertThat(storage.calls).doesNotContain("upload", "delete");
        assertThat(exists(job.relativePath())).isTrue();
        verify(store, never()).markCleaned(any());
    }

    // ---- 사라진 공개 객체(RC-T075) ----

    private UploadJob lost() throws IOException {
        UploadJob job = published(job(1));
        uploadable.clear();
        storage.objects.clear();
        publishedJobs.add(job);
        when(store.isRestorable(job)).thenReturn(true);
        when(store.confirmRestored(job)).thenReturn(true);
        return job;
    }

    @Test
    void restoresALostObjectFromTheLocalResultUnderTheSameName() throws Exception {
        UploadJob job = lost();
        service.tick();
        assertThat(storage.objects).containsOnlyKeys(job.objectKey());
        assertThat(storage.objects.get(job.objectKey()).etag()).isEqualTo(job.objectEtag());
        InOrder order = inOrder(store);
        order.verify(store).recordObject(job);
        order.verify(store).confirmRestored(job);
    }

    /** 정리하기 전에 다시 볼 때도 같은 방법으로 되살리고, 되살린 뒤에야 지운다. */
    @Test
    void restoresBeforeCleaning() throws Exception {
        UploadJob job = lost();
        publishedJobs.clear();
        uncleaned.add(job);
        service.tick();
        assertThat(storage.objects).containsKey(job.objectKey());
        assertThat(exists(job.relativePath())).isTrue();
        pass(Duration.ofMinutes(10));
        service.tick();
        assertThat(exists(job.relativePath())).isFalse();
    }

    @Test
    void doesNotRestoreWhatMustNotBePublic() throws Exception {
        UploadJob job = lost();
        when(store.isRestorable(job)).thenReturn(false);
        service.tick();
        assertThat(storage.objects).isEmpty();
        verify(store, never()).markObjectMissing(any());
    }

    /** 올리는 동안 삭제·만료됐으면 이번에 만든 객체를 지운다. */
    @Test
    void removesTheRestoredObjectWhenItIsNoLongerAllowed() throws Exception {
        UploadJob job = lost();
        when(store.confirmRestored(job)).thenReturn(false);
        service.tick();
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void keepsTheRestoredObjectWhenTheDatabaseCannotAnswer() throws Exception {
        UploadJob job = lost();
        when(store.confirmRestored(job)).thenThrow(new DataAccessResourceFailureException("test"));
        service.tick();
        assertThat(storage.objects).hasSize(1);
    }

    @Test
    void recordsALossThatCannotBeRestored() throws Exception {
        UploadJob gone = lost();
        Files.delete(root.resolve(gone.relativePath()));
        service.tick();
        verify(store).markObjectMissing(gone);
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void aChangedLocalResultIsNotUsedToRestore() throws Exception {
        UploadJob job = lost();
        write(job.relativePath(), "MERGED VIDEO");
        service.tick();
        verify(store).markObjectMissing(job);
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void anObjectThatIsThereClearsTheRecordedLoss() throws Exception {
        UploadJob job = lost();
        storage.objects.put(job.objectKey(), new StoredObject(job.sizeBytes(), job.objectEtag()));
        service.tick();
        verify(store).markObjectsFound(Set.of(job.objectKey()));
        assertThat(storage.calls).doesNotContain("upload");
    }

    // ---- 쓰지 않는 객체(RC-T066) ----

    private String orphan() {
        String key = "recordings/" + HEX + "/" + UUID.randomUUID() + ".mp4";
        storage.objects.put(key, new StoredObject(5, "etag-1"));
        when(store.isUnusedObject(key, Instant.EPOCH)).thenReturn(true);
        return key;
    }

    @Test
    void deletesAnObjectThatIsCertainlyUnusedOnceADay() throws Exception {
        String key = orphan();
        String unknown = "recordings/" + HEX + "/" + UUID.randomUUID() + ".mp4";
        storage.objects.put(unknown, new StoredObject(5, "etag-1"));
        service.tick();
        assertThat(storage.objects).containsOnlyKeys(unknown);
        verify(store).markObjectDeleted(key);

        pass(Duration.ofHours(23));
        service.tick();
        assertThat(storage.lists).isEqualTo(1);
        pass(Duration.ofHours(1));
        service.tick();
        assertThat(storage.lists).isEqualTo(2);
    }

    /** 목록을 읽은 뒤 삭제 직전에 다시 본다. */
    @Test
    void keepsAnObjectWhoseStateChangedBeforeTheDeletion() throws Exception {
        String key = orphan();
        when(store.isUnusedObject(key, Instant.EPOCH)).thenReturn(true, false);
        service.tick();
        assertThat(storage.objects).containsKey(key);
        assertThat(storage.calls).doesNotContain("delete");
    }

    /** 대사가 실패해도 업로드를 막지 않는다. */
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"TEMPORARY", "MISCONFIGURED"})
    void aFailedComparisonDoesNotStopUploads(Reason reason) throws Exception {
        storage.failures.put("list", reason);
        service.tick();
        UploadJob job = job(1);
        service.tick();
        verify(store).publish(eq(job), anyString());
        assertThat(storage.lists).isEqualTo(1);
        pass(Duration.ofMinutes(30));
        service.tick();
        assertThat(storage.lists).isEqualTo(2);
    }

    /** 업로드가 계속 실패해도 대사는 하루 한 번 한다. 업로드를 다시 할 때마다 하지는 않는다. */
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"TEMPORARY", "UNREADABLE"})
    void anUploadThatKeepsFailingDoesNotStopTheComparison(Reason reason) throws Exception {
        job(1);
        storage.failures.put("upload", reason);
        String key = orphan();
        service.tick();
        assertThat(storage.objects).doesNotContainKey(key);
        for (int minute = 0; minute < 60; minute++) {
            pass(Duration.ofMinutes(1));
            service.tick();
        }
        assertThat(storage.lists).isEqualTo(1);
    }

    @Test
    void anInternalErrorWhileUploadingDoesNotStopTheComparison(CapturedOutput output) {
        when(store.findUploadable()).thenThrow(new DataAccessResourceFailureException("test"));
        service.tick();
        assertThat(storage.lists).isEqualTo(1);
        assertThat(output).contains("업로드를 1분 뒤에 다시 한다").contains("DataAccessResourceFailureException");
    }

    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"MISCONFIGURED", "CANCELLED"})
    void anUploadFailureThatStopsEverythingStopsTheComparisonToo(Reason reason) throws Exception {
        job(1);
        storage.failures.put("upload", reason);
        service.tick();
        assertThat(storage.lists).isZero();
    }

    /** 대사까지 실패해도 다시 하는 시각과 알리는 이유는 업로드의 실패가 정한다. */
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"TEMPORARY", "MISCONFIGURED", "CANCELLED"})
    void aFailedComparisonDoesNotHideTheUploadFailure(Reason comparison, CapturedOutput output) throws Exception {
        UploadJob job = job(1);
        storage.failures.put("upload", Reason.UNREADABLE);
        storage.failures.put("list", comparison);
        service.tick();
        assertThat(storage.lists).isEqualTo(1);
        assertThat(output).contains("업로드를 1분 뒤에 다시 한다: reason=UNREADABLE").contains("객체 대사 실패")
                .doesNotContain("Storage 설정을 확인해야 한다");

        storage.failures.remove("upload");
        pass(Duration.ofMinutes(1));
        service.tick();
        verify(store).publish(eq(job), anyString());
        assertThat(storage.lists).as("실패한 대사는 30분 뒤에 다시 한다").isEqualTo(1);
    }

    /** 응답을 잃어도 장부에는 남도록 올리기 전에 적는다. */
    @Test
    void recordsTheObjectBeforeUploading() throws Exception {
        UploadJob job = job(1);
        storage.duringUpload = () -> verify(store).recordObject(job);
        service.tick();
        assertThat(storage.calls).contains("upload");
    }

    /** HEAD의 404만으로는 객체가 없는지 버킷이 없는지 모른다. */
    @Test
    void aMissingBucketFoundWhileCleaningIsAMisconfiguration() throws Exception {
        UploadJob job = job(1);
        uploadable.clear();
        uncleaned.add(new UploadJob(1, 1, 20, HEX, job.token(), job.relativePath(), job.sizeBytes(), job.sha256(),
                job.fileModifiedAt(), "etag-1"));
        storage.failures.put("check", Reason.MISCONFIGURED);

        service.tick();
        storage.calls.clear();
        pass(Duration.ofMinutes(29));
        service.tick();
        assertThat(storage.calls).as("설정 오류로 보고 전체를 멈춘다").isEmpty();
        pass(Duration.ofMinutes(1));
        service.tick();
        assertThat(storage.calls).containsExactly("check");
        assertThat(root.resolve(job.relativePath())).exists();
    }

    @Test
    void doesNotDeleteWhileTheStorageCannotBeAsked() throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        storage.failures.put("find", Reason.TEMPORARY);
        service.tick();
        assertThat(exists(job.relativePath())).isTrue();
        verify(store, never()).markCleaned(any());
    }

    /** 지우지 못한 파일이 있으면 끝난 것으로 적지 않는다. 10초마다 되풀이하지도 않는다. */
    @Test
    void retriesLaterWhenAFileCannotBeDeleted() throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        Path directory = root.resolve(segment(1).getRelativePath() + ".d/x");
        Files.createDirectories(directory);
        RecordingSegment folder = mock(RecordingSegment.class);
        when(folder.getRelativePath()).thenReturn(segment(1).getRelativePath() + ".d");
        when(folder.getSizeBytes()).thenReturn(1L);
        when(folder.getModifiedAt()).thenReturn(Instant.EPOCH);
        when(store.startCleaning(job)).thenReturn(Optional.of(List.of(folder)));

        service.tick();
        int asked = storage.calls.size();
        pass(Duration.ofSeconds(10));
        service.tick();

        verify(store, never()).markCleaned(any());
        assertThat(storage.calls).hasSize(asked);
        pass(Duration.ofMinutes(10));
        service.tick();
        assertThat(storage.calls.size()).isGreaterThan(asked);
    }

    /** 정리 하나가 Storage나 DB 때문에 실패해도 다른 녹화의 정리와 업로드는 같은 회차에 이어진다. */
    @Test
    void aCleaningThatFailsBlocksNeitherOtherCleaningsNorUploads() throws Exception {
        UploadJob unreachable = published(job(1));
        UploadJob unrecorded = published(job(2));
        UploadJob fine = published(job(3));
        uploadable.clear();
        uncleaned.addAll(List.of(unreachable, unrecorded, fine));
        UploadJob waiting = job(4);
        storage.unreachable.add(unreachable.objectKey());
        doThrow(new IllegalStateException("db")).when(store).markCleaned(unrecorded);

        service.tick();

        verify(store).markCleaned(fine);
        verify(store).publish(eq(waiting), anyString());
        assertThat(exists(unreachable.relativePath())).as("확인하지 못한 객체의 파일은 남긴다").isTrue();

        storage.unreachable.clear();
        uncleaned.removeAll(List.of(unrecorded, fine));
        pass(Duration.ofMinutes(10));
        service.tick();
        verify(store).markCleaned(unreachable);
        assertThat(exists(unreachable.relativePath())).isFalse();
    }

    /** 사라진 객체를 되살릴 파일을 읽지 못하면 그 녹화만 미룬다. */
    @Test
    void aLocalResultThatCannotBeReadWhileRestoringBlocksNothingElse() throws Exception {
        UploadJob lost = published(job(1));
        UploadJob fine = published(job(2));
        storage.objects.remove(lost.objectKey());
        storage.unreadable.add(lost.objectKey());
        when(store.isRestorable(lost)).thenReturn(true);
        uploadable.clear();
        uncleaned.addAll(List.of(lost, fine));
        UploadJob waiting = job(3);

        service.tick();

        verify(store).markCleaned(fine);
        verify(store).publish(eq(waiting), anyString());
        assertThat(exists(lost.relativePath())).isTrue();

        uncleaned.remove(fine);
        storage.calls.clear();
        pass(Duration.ofMinutes(10).minusNanos(1));
        service.tick();
        assertThat(storage.calls).as("10분 동안 다시 요청하지 않는다").isEmpty();
        pass(Duration.ofNanos(1));
        service.tick();
        assertThat(storage.calls).contains("upload");
    }

    /** 일시 장애로 미룬 뒤에 객체가 다르다고 확인되면 그때 알린다. 되풀이하지는 않는다. */
    @Test
    void reportsADifferentObjectOnceEvenAfterATemporaryFailure(CapturedOutput output) throws Exception {
        UploadJob job = published(job(1));
        uploadable.clear();
        uncleaned.add(job);
        storage.unreachable.add(job.objectKey());
        service.tick();
        storage.unreachable.clear();
        storage.objects.put(job.objectKey(), new StoredObject(job.sizeBytes(), "other-1"));

        for (int i = 0; i < 2; i++) {
            pass(Duration.ofMinutes(10));
            service.tick();
        }

        assertThat(output.getAll().split("공개한 객체가 다르다", -1)).hasSize(2);
    }

    @Test
    void aCleaningThatFailsRightAfterThePublicationDoesNotDelayTheNextUpload() throws Exception {
        UploadJob first = job(1);
        UploadJob second = job(2);
        when(store.publish(eq(first), anyString())).thenAnswer(call -> {
            uploadable.remove(first);
            storage.unreachable.add(first.objectKey());
            return Publication.PUBLISHED;
        });

        service.tick();
        verify(store).publish(eq(second), anyString());
        assertThat(exists(first.relativePath())).isTrue();

        UploadJob third = job(3);
        service.tick();
        verify(store).publish(eq(third), anyString());
    }

    @Test
    void aMisconfigurationFoundRightAfterThePublicationStillStopsEverything() throws Exception {
        UploadJob first = job(1);
        UploadJob second = job(2);
        when(store.publish(eq(first), anyString())).thenAnswer(call -> {
            uploadable.remove(first);
            storage.failures.put("find", Reason.MISCONFIGURED);
            return Publication.PUBLISHED;
        });

        service.tick();
        storage.calls.clear();
        pass(Duration.ofMinutes(29));
        service.tick();

        verify(store, never()).publish(eq(second), anyString());
        assertThat(storage.calls).isEmpty();
        assertThat(exists(first.relativePath())).isTrue();
    }

    @Test
    void stoppingWhileCleaningStartsNeitherAnotherCleaningNorAnUpload() throws Exception {
        UploadJob first = published(job(1));
        UploadJob second = published(job(2));
        uploadable.clear();
        uncleaned.addAll(List.of(first, second));
        job(3);
        when(store.startCleaning(first)).thenAnswer(call -> {
            service.stop();
            throw new IllegalStateException("db");
        });

        service.tick();

        assertThat(storage.calls).containsExactly("sweep", "find");
        assertThat(exists(second.relativePath())).isTrue();
        verify(store, never()).publish(any(), anyString());
    }

    // ---- 미완료 업로드 정리와 종료 ----

    @Test
    void sweepsAtStartAndOnceADayBeforeUploading() throws Exception {
        service.tick();
        pass(Duration.ofHours(23));
        service.tick();
        assertThat(storage.calls).containsExactly("sweep");
        pass(Duration.ofHours(1));
        job(1);
        service.tick();
        assertThat(storage.calls.subList(0, 4)).containsExactly("sweep", "sweep", "find", "upload");
    }

    @Test
    void stoppingCancelsTheUploadAndStartsNothingElse() throws Exception {
        UploadJob first = job(1);
        job(2);
        storage.duringUpload = service::stop;
        service.tick();
        assertThat(storage.calls.stream().filter("upload"::equals)).hasSize(1);
        verify(store, never()).publish(any(), anyString());
        verify(store, never()).fail(any(), anyLong());
        assertThat(exists(first.relativePath())).isTrue();

        service.tick();
        assertThat(storage.calls.stream().filter("upload"::equals)).hasSize(1);
    }

    // ---- 물리 정리와 번갈아(RC-T092) ----

    /** Storage를 쓸 수 없어도 로컬 파일은 지운다. */
    @Test
    void cleansLocalFilesWithoutConfigurationAndDuringAPause() throws Exception {
        storage.configured = false;
        service.tick();
        verify(purge, times(1)).purgeFiles();
        verify(purge, never()).purgeObjects();

        storage.configured = true;
        job(1);
        storage.failures.put("upload", Reason.TEMPORARY);
        service.tick();
        org.mockito.Mockito.clearInvocations(purge);
        pass(Duration.ofSeconds(10));
        service.tick();
        verify(purge, times(1)).purgeFiles();
        verify(purge, never()).purgeObjects();
    }

    /** 어느 쪽이 밀려도 정리 한 차례와 업로드 하나가 번갈아 진행된다. */
    @Test
    void takesOnePurgeTurnBeforeEveryUpload() throws Exception {
        List<String> order = new ArrayList<>();
        for (long id = 1; id <= 3; id++) {
            job(id);
        }
        org.mockito.Mockito.doAnswer(call -> order.add("files")).when(purge).purgeFiles();
        org.mockito.Mockito.doAnswer(call -> order.add("objects")).when(purge).purgeObjects();
        storage.duringUpload = () -> order.add("upload");

        service.tick();

        assertThat(order).containsExactly("files", "objects", "upload", "files", "objects", "upload", "files",
                "objects", "upload", "files", "objects");
    }

    @Test
    void aMisconfiguredStorageFoundByThePurgePausesTheUploadsToo() throws Exception {
        UploadJob job = job(1);
        org.mockito.Mockito.doThrow(new UploadException(Reason.MISCONFIGURED, "test")).when(purge).purgeObjects();
        service.tick();
        verify(store, never()).publish(eq(job), anyString());
        pass(Duration.ofMinutes(29));
        service.tick();
        verify(purge, times(1)).purgeObjects();
    }

    /** 지운 녹화를 올리는 중이면 바로 멈추고 다음 녹화로 넘어간다. Storage 장애로 세지 않는다. */
    @Test
    void cancelsOnlyTheUploadOfTheDeletedRecording() throws Exception {
        UploadJob deleted = job(1);
        UploadJob other = job(2);
        storage.duringUpload = () -> {
            service.cancel(1);
            uploadable.remove(deleted);
        };
        service.tick();
        verify(store, never()).publish(eq(deleted), anyString());
        verify(store, never()).fail(eq(deleted), anyLong());
        verify(store).publish(eq(other), anyString());
        assertThat(storage.objects).containsOnlyKeys(other.objectKey());
    }

    /** 객체 대사가 여러 객체를 되살려도 그 사이에 정리가 진행된다. */
    @Test
    void takesAPurgeTurnBeforeEveryRestore() throws Exception {
        for (long id = 1; id <= 2; id++) {
            UploadJob job = job(id);
            publishedJobs.add(new UploadJob(id, id, 20, HEX, job.token(), job.relativePath(), job.sizeBytes(),
                    job.sha256(), job.fileModifiedAt(), objectOf(CONTENT.getBytes(StandardCharsets.US_ASCII)).etag()));
        }
        uploadable.clear();
        when(store.isRestorable(any())).thenReturn(true);
        when(store.confirmRestored(any())).thenReturn(true);
        service.tick();
        assertThat(storage.objects).hasSize(2);
        verify(purge, times(3)).purgeObjects();
        verify(purge, times(3)).purgeFiles();
    }

    @Test
    void stopsThePurgeTogether() {
        service.stop();
        verify(purge).stop();
        service.tick();
        verify(purge, never()).purgeFiles();
    }
}
