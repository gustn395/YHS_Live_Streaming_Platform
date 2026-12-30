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
import com.yhs.livestreaming.recording.app.FileLookup;
import com.yhs.livestreaming.recording.app.FakeMembers;
import com.yhs.livestreaming.recording.app.FolderListing;
import com.yhs.livestreaming.recording.app.ObservedFile;
import com.yhs.livestreaming.recording.app.PostprocessStore;
import com.yhs.livestreaming.recording.app.ProcessJob;
import com.yhs.livestreaming.recording.app.ProcessOutcome;
import com.yhs.livestreaming.recording.app.RecordingProperties;
import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.app.ReplayStorage;
import com.yhs.livestreaming.recording.app.StorageProperties;
import com.yhs.livestreaming.recording.app.RecordingStore;
import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.app.UploadService;
import com.yhs.livestreaming.recording.app.ReplayEligibility;
import com.yhs.livestreaming.recording.app.UploadStore;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.Overrun;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingFile;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import com.yhs.livestreaming.recording.domain.RecordingResult.Measures;
import com.yhs.livestreaming.recording.domain.RecordingResult.ResultFile;
import com.yhs.livestreaming.recording.domain.RecordingStatus;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import software.amazon.awssdk.services.s3.S3Client;

/** 실제 PostgreSQL·SeaweedFS·파일로 업로드부터 정리까지 이어 본다(RC-T018·RC-T019·RC-T021·RC-T023·RC-T064). */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({GlobalJpaConfig.class, RecordingRepositoryAdapter.class, PostprocessRepositoryAdapter.class,
        UploadRepositoryAdapter.class, RecordingStore.class, PostprocessStore.class, UploadStore.class,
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
    private FakeMembers members;
    @Autowired
    private RecordingRepository recordings;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> requests = new ArrayList<>();
    private Runnable onUpload = () -> { };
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
        jdbc.execute("TRUNCATE recordings, recording_segments, recording_results, recording_timeline, recording_gaps "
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
                    if (method.getName().equals("upload")) {
                        onUpload.run();
                    }
                    try {
                        return method.invoke(storage, arguments);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                });
        String secret = "0123456789abcdef0123456789abcdef";
        return new UploadService(uploads, checked, new LocalRecordingFiles(new RecordingProperties("a" + secret,
                "b" + secret, "c" + secret, root, null, null, null, null, null, null, null, null)));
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
}
