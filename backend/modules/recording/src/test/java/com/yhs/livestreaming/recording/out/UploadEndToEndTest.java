package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.recording.app.Admission;
import com.yhs.livestreaming.recording.app.DeleteResult;
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FakeMembers;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.LateFile;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.PostprocessStore;
import com.yhs.livestreaming.recording.app.ProcessJob;
import com.yhs.livestreaming.recording.app.ProcessOutcome;
import com.yhs.livestreaming.recording.app.PurgeService;
import com.yhs.livestreaming.recording.app.PurgeStore;
import com.yhs.livestreaming.recording.app.RecordingFiles;
import com.yhs.livestreaming.recording.app.RecordingProperties;
import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.app.ReplayStorage;
import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.app.RecordingStore;
import com.yhs.livestreaming.recording.app.UploadException;
import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.app.UploadService;
import com.yhs.livestreaming.recording.app.ReplayEligibility;
import com.yhs.livestreaming.recording.app.UploadStore;
import com.yhs.livestreaming.recording.domain.ScannedFile;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.FileScan;
import com.yhs.livestreaming.recording.domain.Overrun;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.RecordingResult.Measures;
import com.yhs.livestreaming.recording.domain.RecordingResult.ResultFile;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import com.yhs.livestreaming.recording.domain.TrackScan;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** 실제 PostgreSQL·SeaweedFS·파일로 업로드부터 정리까지 이어 본다(RC-T018·RC-T019·RC-T021·RC-T023·RC-T064). */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, RecordingRepositoryAdapter.class, PostprocessRepositoryAdapter.class,
        UploadRepositoryAdapter.class, PurgeRepositoryAdapter.class, ReplayRepositoryAdapter.class, RecordingStore.class, PostprocessStore.class,
        UploadStore.class, PurgeStore.class,
        ReplayEligibility.class, UploadEndToEndTest.Config.class})
@Testcontainers
class UploadEndToEndTest {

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

    @Container
    static SeaweedFsContainer server = new SeaweedFsContainer();

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final String BUCKET = "replays";
    private static final byte[] MERGED = "merged video".repeat(1000).getBytes(StandardCharsets.US_ASCII);
    private static S3Client raw;

    @TempDir
    Path root;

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

    private final List<String> requests = new ArrayList<>();
    private Runnable onUpload = () -> { };
    /** 공개한 뒤의 객체 확인, 곧 로컬 파일을 지우기 직전에 한 번 부른다. */
    private Runnable onCheckBeforeDelete = () -> { };
    /** 지우는 요청을 대신 처리한다. null을 돌려주면 실제로 지운다. */
    private Function<String, DeleteResult> onDelete = path -> null;
    private boolean refusesDeletion;
    private Path original;
    private Path merged;

    @BeforeAll
    static void createBucket() {
        raw = server.rawClient();
        raw.createBucket(b -> b.bucket(BUCKET));
    }

    @BeforeEach
    void processedRecording() throws Exception {
        ENDED.put(10L, Instant.now());
        members.statuses.clear();
        RecordingFile file = RecordingFile.fromName(HEX, "2026-12-29_00-00-01-000000_Z.mp4").orElseThrow();
        original = write(file.relativePath(), "original".getBytes(StandardCharsets.US_ASCII));
        store.register(new BroadcastStatusView(10, 20, BroadcastState.ENDED, null, HEX), Admission.allowed(),
                List.of(file));
        FolderListing listing = FolderListing.of(List.of(new ObservedFile(file, 8, modifiedAt(original))));
        store.close(recording().getId(), file.relativePath(), CloseEvidence.HOOK, null,
                FileLookup.found(8, modifiedAt(original)));
        store.finishIngest(recording().getId(), listing, Map.of());
        ProcessJob job = postprocess.claim(recording().getId()).orElseThrow();
        String relative = "processed/" + HEX + "/" + job.token() + ".mp4";
        merged = write(relative, MERGED);
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(MERGED));
        RecordingResult result = RecordingResult.of(job.recordingId(), job.token(),
                new Measures(2000, 8, true, false, 0, 0, new Overrun(null, false, 0, 0, Overrun.Cause.NONE)))
                .withFile(new ResultFile(relative, MERGED.length, 2000, sha256, modifiedAt(merged)));
        assertThat(postprocess.confirm(job, ProcessOutcome.processed(result, List.of(), List.of()))).isTrue();
    }

    @AfterEach
    void clean() {
        jdbc.execute("DROP TRIGGER IF EXISTS refuse_publication ON recordings");
        jdbc.execute("TRUNCATE recordings, recording_segments, recording_results, recording_timeline, recording_gaps, "
                + "recording_objects "
                + "RESTART IDENTITY CASCADE");
        raw.listObjectsV2(b -> b.bucket(BUCKET)).contents()
                .forEach(object -> raw.deleteObject(b -> b.bucket(BUCKET).key(object.key())));
    }

    private Path write(String relative, byte[] content) throws Exception {
        Path path = root.resolve(relative);
        Files.createDirectories(path.getParent());
        return Files.write(path, content);
    }

    private static Instant modifiedAt(Path path) throws Exception {
        return Files.getLastModifiedTime(path).toInstant().truncatedTo(ChronoUnit.MICROS);
    }

    private Recording recording() {
        return recordings.findByBroadcastId(10).orElseThrow();
    }

    private int objects() {
        return raw.listObjectsV2(b -> b.bucket(BUCKET)).keyCount();
    }

    /** 새로 기동한 Backend의 업로드. 모든 Storage 호출에서 트랜잭션이 없음을 확인한다. */
    private UploadService service() {
        S3ReplayStorage storage = new S3ReplayStorage(new StorageProperties(server.endpoint().toString(), BUCKET,
                SeaweedFsContainer.ACCESS_KEY, SeaweedFsContainer.SECRET_KEY, null));
        ReplayStorage checked = (ReplayStorage) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {ReplayStorage.class}, (proxy, method, arguments) -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    requests.add(method.getName());
                    if (method.getName().equals("delete") && refusesDeletion) {
                        throw new UploadException(UploadException.Reason.TEMPORARY, "test");
                    }
                    if (method.getName().equals("upload")) {
                        onUpload.run();
                    }
                    if (method.getName().equals("find") && recording().isPublished()) {
                        Runnable once = onCheckBeforeDelete;
                        onCheckBeforeDelete = () -> { };
                        once.run();
                    }
                    try {
                        return method.invoke(storage, arguments);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                });
        String secret = "0123456789abcdef0123456789abcdef";
        LocalRecordingFiles files = new LocalRecordingFiles(new RecordingProperties("a" + secret,
                "b" + secret, "c" + secret, root, null, null, null, null, null, null, null, null));
        RecordingFiles checkedFiles = (RecordingFiles) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {RecordingFiles.class}, (proxy, method, arguments) -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    DeleteResult answer = method.getName().equals("delete") ? onDelete.apply((String) arguments[0])
                            : null;
                    return answer != null ? answer : method.invoke(files, arguments);
                });
        return new UploadService(uploads, checked, checkedFiles,
                new PurgeService(purges, uploads, recordings, checkedFiles, checked));
    }

    @Test
    void uploadsPublishesAndCleansWithoutHoldingATransaction() {
        service().tick();

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(recording().getPublishedAt()).isNotNull();
        assertThat(raw.getObjectAsBytes(b -> b.bucket(BUCKET).key(objectKey())).asByteArray()).isEqualTo(MERGED);
        assertThat(merged).doesNotExist();
        assertThat(original).doesNotExist();
        assertThat(uploads.findUncleaned()).isEmpty();
        assertThat(uploads.sumStoredBytes()).isEqualTo(MERGED.length);
        assertThat(requests).contains("upload");
    }

    private String objectKey() {
        return raw.listObjectsV2(b -> b.bucket(BUCKET)).contents().get(0).key();
    }

    /** 업로드 뒤 DB가 공개를 거부한다. 다시 기동하면 올린 객체를 재사용해 객체와 공개 결과가 하나씩이다. */
    @Test
    void aDatabaseFailureAfterTheUploadLeadsToOneObjectAndOnePublication() {
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION refuse_publication() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'refused'; END $$""");
        jdbc.execute("CREATE TRIGGER refuse_publication BEFORE UPDATE ON recordings FOR EACH ROW "
                + "WHEN (NEW.status = 'PUBLISHED') EXECUTE FUNCTION refuse_publication()");
        service().tick();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(objects()).isEqualTo(1);
        assertThat(merged).exists();
        assertThat(original).exists();

        jdbc.execute("DROP TRIGGER refuse_publication ON recordings");
        service().tick();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(objects()).isEqualTo(1);
        assertThat(requests.stream().filter("upload"::equals)).hasSize(1);
        assertThat(merged).doesNotExist();
    }

    /** 올리는 동안 방송이 삭제됐다. 공개하지 않고 방금 만든 객체만 지운다. */
    @Test
    void aBroadcastDeletedDuringTheUploadIsNotPublished() {
        UploadJob job = uploads.findUploadable().get(0);
        assertThat(uploads.isWanted(job)).isTrue();
        UploadService service = service();
        onUpload = () -> ENDED.remove(10L);
        service.tick();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(objects()).isZero();
        assertThat(merged).exists();
    }

    /** 올리는 동안 방송자가 탈퇴했다. 공개하지 않고 방금 만든 객체만 지운다. */
    @Test
    void anOwnerWithdrawingDuringTheUploadIsNotPublished() {
        onUpload = this::withdraw;
        service().tick();
        assertThat(requests).contains("upload");
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PROCESSED);
        assertThat(objects()).isZero();
        assertThat(merged).exists();
        requests.clear();
        service().tick();
        assertThat(requests).as("다시 올리지 않는다").doesNotContain("upload");
    }

    /** 사라진 객체를 되살리는 동안 방송자가 탈퇴했다. 다시 올린 객체를 남기지 않고 그 뒤에도 되살리지 않는다. */
    @Test
    void anOwnerWithdrawingDuringTheRestorationLeavesNoObject() throws Exception {
        service().tick();
        String key = objectKey();
        write(uploads.findPublished().get(0).relativePath(), MERGED);
        raw.deleteObject(b -> b.bucket(BUCKET).key(key));
        requests.clear();

        onUpload = this::withdraw;
        service().tick();
        assertThat(requests).contains("upload");
        assertThat(objects()).isZero();
        requests.clear();
        service().tick();
        assertThat(requests).as("다시 올리지 않는다").doesNotContain("upload");
        assertThat(objects()).isZero();
    }

    private void withdraw() {
        members.statuses.put(20L, MemberAccountStatus.WITHDRAWN);
    }

    // ---- 로컬 정리와 보류의 경쟁(RC-T085) ----

    private Path late;

    /** 공개한 뒤 늦은 파일을 등록하고, 유실이 확인돼 공개를 보류로 바꾼다. */
    private void withhold() {
        RecordingFile file = RecordingFile.fromName(HEX, "2026-12-29_00-00-03-000000_Z.mp4").orElseThrow();
        try {
            late = write(file.relativePath(), "late".getBytes(StandardCharsets.US_ASCII));
            store.addFiles(recording().getId(), List.of(file));
            store.close(recording().getId(), file.relativePath(), CloseEvidence.INDIRECT, null,
                    FileLookup.found(4, modifiedAt(late)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        LateFile found = postprocess.findLateFiles().get(0);
        TrackScan track = new TrackScan(1, 0, 9_000_000, List.of(), List.of(), 0, 0);
        assertThat(postprocess.judgeLate(found, Optional.of(new ScannedFile(found.segment().getId(),
                found.segment().getStartedAt(), found.segment().getModifiedAt(), 4,
                new FileScan(FileScan.Damage.NONE, List.of(), track, TrackScan.EMPTY))))).isTrue();
    }

    private Object cleanedAt() {
        return jdbc.queryForMap("SELECT * FROM recording_results").get("local_cleaned_at");
    }

    /** 객체를 확인하는 동안 보류가 커밋됐다. 병합 결과와 원본을 모두 남기고, 다시 기동해도 지우지 않는다. */
    @Test
    void withholdingDuringTheObjectCheckKeepsEveryLocalFile() {
        onCheckBeforeDelete = this::withhold;
        service().tick();
        assertThat(late).as("보류를 실제로 끼워 넣었다").exists();
        service().tick();

        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(merged).exists();
        assertThat(original).exists();
        assertThat(late).exists();
        assertThat(cleanedAt()).isNull();
        assertThat(objects()).isEqualTo(1);
    }

    /** 정리를 미룬 사이 보류가 먼저 커밋됐다. 다음 회차는 지우지 않는다. */
    @Test
    void withholdingBeforeTheObjectCheckKeepsEveryLocalFile() {
        onCheckBeforeDelete = () -> {
            throw new IllegalStateException("storage");
        };
        service().tick();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.PUBLISHED);
        assertThat(merged).exists();
        withhold();

        service().tick();

        assertThat(merged).exists();
        assertThat(original).exists();
        assertThat(late).exists();
        assertThat(cleanedAt()).isNull();
    }

    /**
     * 정리가 먼저 권한을 얻고 병합 결과를 지운 뒤 보류됐고, 원본은 지우지 못한 채 종료됐다. 다시 기동하면 권한을 얻을 때의 대상만 이어서 지운다.
     * 그 뒤에 온 늦은 파일은 남긴다.
     */
    @Test
    void cleaningThatStartedFirstFinishesItsOwnFilesAfterTheWithholding() {
        cleanPartlyThenWithhold();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(merged).doesNotExist();
        assertThat(original).exists();
        assertThat(cleanedAt()).isNull();

        service().tick();

        assertThat(original).doesNotExist();
        assertThat(late).as("권한을 얻은 뒤에 온 파일").exists();
        assertThat(cleanedAt()).isNotNull();
        assertThat(recording().getStatus()).isEqualTo(RecordingStatus.WITHHELD);
        assertThat(objects()).as("보류한 객체도 남는다").isEqualTo(1);
        assertThat(uploads.findUncleaned()).isEmpty();
    }

    private void cleanPartlyThenWithhold() {
        onDelete = path -> {
            if (!path.endsWith(original.getFileName().toString())) {
                return null;
            }
            withhold();
            onDelete = again -> null;
            return DeleteResult.FAILED;
        };
        service().tick();
    }

    /** 권한을 얻은 뒤 보류됐는데 객체까지 사라졌다. 되살리지도, 남은 원본을 지우지도 않는다. */
    @Test
    void cleaningThatStartedFirstKeepsTheRestWhileTheObjectIsMissing() {
        cleanPartlyThenWithhold();
        String key = objectKey();
        UploadJob job = uploads.findUncleaned().get(0);
        raw.deleteObject(b -> b.bucket(BUCKET).key(key));

        service().tick();
        assertThat(original).exists();
        assertThat(objects()).as("보류한 객체는 되살리지 않는다").isZero();
        assertThat(uploads.findUncleaned()).containsExactly(job);
        assertThat(late).exists();
        assertThat(cleanedAt()).isNull();
    }

    // ---- 삭제와 만료의 물리 정리(RC-T036~RC-T038·RC-T084·RC-T088) ----

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private void retryNow() {
        jdbc.update("UPDATE recordings SET object_purge_next_at = now() - interval '1 minute'");
    }

    @Test
    void removesTheObjectAndTheDetailsOfADeletedRecording() {
        service().tick();
        purges.delete(recording().getId());
        service().tick();

        assertThat(objects()).isZero();
        assertThat(recording().getPurgedAt()).isNotNull();
        assertThat(count("recording_segments") + count("recording_results")).isZero();
        assertThat(count("recording_objects")).isEqualTo(1);
        assertThat(uploads.sumStoredBytes()).isZero();
    }

    @Test
    void removesTheFilesOfARecordingDeletedBeforeItsUpload() {
        purges.delete(recording().getId());
        service().tick();
        assertThat(merged).doesNotExist();
        assertThat(original).doesNotExist();
        assertThat(requests).doesNotContain("upload");
        assertThat(recording().getPurgedAt()).isNotNull();
    }

    /** 로컬 파일을 지우지 못해도 객체는 지우고, 그만큼 용량을 줄인다. */
    @Test
    void theObjectAndItsBytesGoEvenWhenTheLocalFilesCannotBeDeleted() {
        onDelete = path -> DeleteResult.FAILED;
        service().tick();
        assertThat(uploads.sumStoredBytes()).isEqualTo(MERGED.length);
        purges.delete(recording().getId());
        service().tick();

        assertThat(objects()).isZero();
        assertThat(original).exists();
        assertThat(recording().getLocalPurgeFailureCount()).isEqualTo(1);
        assertThat(recording().getPurgedAt()).isNull();
        assertThat(count("recording_results")).isEqualTo(1);
        assertThat(uploads.sumStoredBytes()).isZero();
    }

    /** Storage 삭제가 실패하고 Backend가 다시 떠도 이어서 끝낸다. 삭제 표시는 그대로다. */
    @Test
    void continuesAfterAStorageFailureAndARestart() {
        service().tick();
        purges.delete(recording().getId());
        refusesDeletion = true;
        service().tick();
        assertThat(objects()).isEqualTo(1);
        assertThat(recording().getObjectPurgeFailureCount()).isEqualTo(1);
        assertThat(recording().getLocalPurgedAt()).isNotNull();
        assertThat(recording().isDeleted()).isTrue();
        assertThat(count("recording_results")).as("다 지우기 전에는 하위 자료를 남긴다").isEqualTo(1);
        assertThat(uploads.sumStoredBytes()).isEqualTo(MERGED.length);

        refusesDeletion = false;
        service().tick();
        assertThat(objects()).as("정한 시각까지 기다린다").isEqualTo(1);
        retryNow();
        service().tick();
        assertThat(objects()).isZero();
        assertThat(recording().getPurgedAt()).isNotNull();
    }

    /** 응답을 잃은 업로드가 정리 뒤에 완성됐다. 장부로 찾아 지우고, 모르는 객체는 남긴다. */
    @Test
    void removesAnObjectThatAppearedAfterThePurgeButKeepsAnUnknownOne() {
        service().tick();
        String key = objectKey();
        purges.delete(recording().getId());
        service().tick();
        String unknown = "recordings/" + "f".repeat(32) + "/00000000-0000-0000-0000-000000000000.mp4";
        for (String name : List.of(key, unknown)) {
            raw.putObject(b -> b.bucket(BUCKET).key(name), RequestBody.fromBytes(MERGED));
        }
        service().tick();
        assertThat(objects()).isEqualTo(1);
        assertThat(objectKey()).isEqualTo(unknown);
    }

    /** 되살린 뒤 반영에 실패한 사이 방송자가 탈퇴해 남은 객체도 만료되면 지운다(RC-T084). */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anExpiredObjectOfAWithdrawnOwnerIsRemoved(boolean recordedMissing) {
        service().tick();
        withdraw();
        if (recordedMissing) {
            jdbc.update("UPDATE recording_results SET object_missing_at = now()");
        }
        service().tick();
        assertThat(objects()).as("만료 전").isEqualTo(1);

        jdbc.update("UPDATE recordings SET broadcast_ended_at = now() - interval '30 days 1 minute'");
        ENDED.put(10L, Instant.now().minus(Duration.ofDays(31)));
        refusesDeletion = true;
        service().tick();
        assertThat(objects()).isEqualTo(1);
        refusesDeletion = false;
        retryNow();
        service().tick();
        assertThat(objects()).isZero();
        assertThat(recording().getStatus()).as("만료는 삭제가 아니다").isEqualTo(RecordingStatus.PUBLISHED);
    }

    @Test
    void anUploadCancelledByADeletionLeavesNothingBehind() {
        UploadService service = service();
        onUpload = () -> {
            purges.delete(recording().getId());
            service.cancel(recording().getId());
        };
        service.tick();
        assertThat(objects()).isZero();
        assertThat(raw.listMultipartUploads(b -> b.bucket(BUCKET)).uploads()).isEmpty();
        service.tick();
        assertThat(merged).doesNotExist();
        assertThat(recording().getPurgedAt()).isNotNull();
    }
}
