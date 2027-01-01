package com.yhs.livestreaming.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.recording.app.PostprocessMedia;
import com.yhs.livestreaming.recording.app.PostprocessService;
import com.yhs.livestreaming.recording.app.PostprocessStore;
import com.yhs.livestreaming.recording.app.RecordingActivity;
import com.yhs.livestreaming.recording.app.ReplayStorage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.util.FileSystemUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;
import testsupport.TestAuthentications;

/**
 * 녹화 파일이 생긴 때부터 공개, 삭제와 만료까지 이어서 확인한다(RC-T042, RC-T025·RC-T036의 연결 몫). PostgreSQL, SeaweedFS, FFmpeg, 방송
 * 상태와 이벤트, HTTP API, 주기 검사와 업로드 실행기가 모두 실제이고 MediaMTX의 응답만 대역이다. 후처리는 처리 도중의 상태를 만들기 위해 테스트가
 * 부르고, 처리 중 삭제는 병합 결과를 만든 직후에 잠시 멈춘다. 완료 Hook 없는 마감이 30초를 기다리므로 방송 5개를 함께 진행하고, 테스트마다 자기 방송만 본다.
 */
@SpringBootTest(properties = {"recording.inspection.enabled=true", "recording.admission-threshold-bytes=2",
        "recording.stop-threshold-bytes=1"})
@AutoConfigureMockMvc
@AppIntegrationTest
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIf("hasFfmpeg")
class RecordingFlowIntegrationTest {

    private static final String BUCKET = "replays";
    private static final String ACCESS_KEY = "test" + UUID.randomUUID().toString().replace("-", "");
    private static final String SECRET_KEY = "test" + UUID.randomUUID().toString().replace("-", "");
    private static final Duration LENGTH = Duration.ofSeconds(6);
    private static final Duration LONG = Duration.ofMinutes(2);
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSSSSS'_Z.mp4'")
            .withZone(ZoneOffset.UTC);

    private static final MediaMtxStub MEDIA = new MediaMtxStub();
    private static final GenericContainer<?> STORAGE = new GenericContainer<>("chrislusf/seaweedfs:4.59")
            .withEnv("AWS_ACCESS_KEY_ID", ACCESS_KEY).withEnv("AWS_SECRET_ACCESS_KEY", SECRET_KEY)
            .withCommand("server", "-dir=/data", "-ip.bind=0.0.0.0", "-s3", "-s3.port=8333", "-volume.max=20",
                    "-master.volumeSizeLimitMB=1024")
            .withExposedPorts(8333).waitingFor(Wait.forHttp("/").forPort(8333).forStatusCodeMatching(code -> code < 500)
                    .withStartupTimeout(LONG));

    private static final Path ROOT = temporary("yhs-recordings-");
    private static final Path SAMPLES = temporary("yhs-samples-");

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) throws Exception {
        STORAGE.start();
        assertThat(STORAGE.execInContainer("sh", "-c", "echo 's3.bucket.create -name " + BUCKET + "' | weed shell")
                .getExitCode()).isZero();
        registry.add("recording.root", ROOT::toString);
        registry.add("recording.control-api-base-url", MEDIA::baseUrl);
        registry.add("recording.storage.endpoint",
                () -> "http://" + STORAGE.getHost() + ":" + STORAGE.getMappedPort(8333));
        registry.add("recording.storage.bucket", () -> BUCKET);
        registry.add("recording.storage.access-key", () -> ACCESS_KEY);
        registry.add("recording.storage.secret-key", () -> SECRET_KEY);
    }

    private record Broadcast(long id, String pathId) {
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private BroadcastTransitionApi transitions;
    @Autowired
    private RecordingActivity activity;
    @Autowired
    private PostprocessStore processing;
    @Autowired
    private PostprocessService postprocess;
    @MockitoSpyBean
    private PostprocessMedia media;
    @Autowired
    private ReplayStorage storage;
    @Value("${recording.hook-secret}")
    private String hookSecret;

    private final HttpClient http = HttpClient.newHttpClient();
    private long owner;
    private Broadcast normal;
    private Broadcast reconnected;
    private Broadcast unannounced;
    private Broadcast restarted;
    private Broadcast deletedMeanwhile;

    @BeforeAll
    void playBroadcasts() throws Exception {
        makeSample();
        owner = new ReplayFixtures(jdbc).member("방송자", "ACTIVE");
        normal = broadcast("정상");
        reconnected = broadcast("재연결");
        unannounced = broadcast("이벤트 유실");
        restarted = broadcast("처리 중 재시작");
        deletedMeanwhile = broadcast("처리 중 삭제");

        recordWithoutAnySignal(unannounced);
        UUID first = record(reconnected);
        assertThat(transitions.interrupt(reconnected.id(), first)).isEqualTo(BroadcastTransitionResult.CHANGED);
        for (Broadcast broadcast : List.of(normal, restarted, deletedMeanwhile)) {
            record(broadcast);
            end(broadcast);
        }
        Thread.sleep(LENGTH.toMillis() + 500); // 두 번째 파일이 첫 파일과 겹치지 않게 한다
        record(reconnected);
        end(reconnected);
        await("이벤트와 Hook 없이도 LIVE 방송의 녹화를 찾는다", () -> count("SELECT count(*) FROM recordings "
                + "WHERE broadcast_id = ?", unannounced) == 1);
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now() WHERE id = ?", unannounced.id());
        await("모든 녹화의 수집이 끝난다", () -> jdbc.queryForObject("SELECT count(*) FROM recordings "
                + "WHERE ingest_finished_at IS NOT NULL", Integer.class) == 5);

        // 선점한 뒤 죽은 Backend가 남긴 상태다
        assertThat(processing.claim(recordingOf(restarted))).isPresent();
        await("진행 중인 녹화가 없음을 안다", activity::isIdle);
        deleteWhileProcessing(deletedMeanwhile);

        assertThat(jdbc.queryForObject("SELECT failed_stage FROM recordings WHERE broadcast_id = ?", String.class,
                restarted.id())).isEqualTo("INTERRUPTED");
        jdbc.update("UPDATE recordings SET next_retry_at = now() WHERE broadcast_id = ?", restarted.id()); // 10분이 지났다
        postprocess.tick();
        for (Broadcast broadcast : List.of(normal, reconnected, unannounced, restarted)) {
            await("공개된다", () -> "PUBLISHED".equals(statusOf(broadcast)));
        }
    }

    @AfterAll
    void cleanUp() throws IOException {
        MEDIA.close();
        STORAGE.stop();
        FileSystemUtils.deleteRecursively(ROOT);
        FileSystemUtils.deleteRecursively(SAMPLES);
    }

    // ---- 준비 ----

    /** 로컬에 설정이 없으면 건너뛰고, CI에서는 없으면 실패한다. */
    static boolean hasFfmpeg() {
        boolean installed = System.getenv("RECORDING_FFMPEG_PATH") != null && System.getenv("RECORDING_FFPROBE_PATH") != null;
        assertThat(installed || !"true".equals(System.getenv("CI")))
                .as("CI에는 RECORDING_FFMPEG_PATH와 RECORDING_FFPROBE_PATH가 있어야 한다").isTrue();
        return installed;
    }

    private static Path temporary(String prefix) {
        try {
            return Files.createTempDirectory(prefix);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** MediaMTX처럼 1초 조각으로 나눈 fMP4. */
    private static void makeSample() throws Exception {
        String source = SAMPLES.resolve("source.mkv").toString();
        String seconds = String.valueOf(LENGTH.toSeconds());
        ffmpeg("-f", "lavfi", "-i", "testsrc2=s=320x180:r=30:d=8", "-f", "lavfi", "-i", "sine=f=440:r=48000:d=8",
                "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p", "-g", "30", "-c:a", "libopus", source);
        ffmpeg("-i", source, "-t", seconds, "-map", "0:a", "-map", "0:v", "-c", "copy", "-movflags",
                "+empty_moov+default_base_moof", "-frag_duration", "1000000", SAMPLES.resolve("sample.mp4").toString());
    }

    private static void ffmpeg(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(System.getenv("RECORDING_FFMPEG_PATH"), "-nostdin", "-v", "error",
                "-y"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).inheritIO().start();
        try {
            assertThat(process.waitFor(LONG.toSeconds(), TimeUnit.SECONDS)).as("샘플을 제한 시간 안에 만든다").isTrue();
            assertThat(process.exitValue()).isZero();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw ex;
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().onExit().orTimeout(10, TimeUnit.SECONDS).join(); // 인터럽트돼도 종료를 확인한다
            }
        }
    }

    private Broadcast broadcast(String title) {
        String pathId = UUID.randomUUID().toString().replace("-", "");
        return new Broadcast(jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, ?, ?, 'READY', 0, now(), now()) RETURNING id", Long.class, owner,
                title, pathId), pathId);
    }

    /** 방금 끝난 6초짜리 파일. */
    private String file(Broadcast broadcast, Instant startedAt) throws IOException {
        Path directory = Files.createDirectories(ROOT.resolve("live").resolve(broadcast.pathId()));
        String name = NAME.format(startedAt);
        Files.copy(SAMPLES.resolve("sample.mp4"), directory.resolve(name));
        return name;
    }

    private UUID record(Broadcast broadcast) throws Exception {
        Instant startedAt = Instant.now().minus(LENGTH);
        UUID session = UUID.randomUUID();
        MEDIA.publish(broadcast.pathId(), startedAt);
        assertThat(transitions.confirmPublish(broadcast.id(), owner, session)).isEqualTo(BroadcastTransitionResult.CHANGED);
        String name = file(broadcast, startedAt);
        hook(broadcast, "create", name);
        hook(broadcast, "complete", name);
        MEDIA.stop(broadcast.pathId());
        return session;
    }

    private void end(Broadcast broadcast) {
        assertThat(transitions.end(broadcast.id(), owner)).isEqualTo(BroadcastTransitionResult.CHANGED);
    }

    /** 방송 이벤트와 녹화 Hook이 모두 유실됐다. DB의 상태와 파일만 남는다. */
    private void recordWithoutAnySignal(Broadcast broadcast) throws IOException {
        Instant startedAt = Instant.now().minus(LENGTH);
        jdbc.update("UPDATE broadcasts SET status = 'LIVE', active_stream_session_id = ?, started_at = ? WHERE id = ?",
                UUID.randomUUID(), Timestamp.from(startedAt), broadcast.id());
        file(broadcast, startedAt);
    }

    private void hook(Broadcast broadcast, String event, String name) throws Exception {
        String path = "live/" + broadcast.pathId();
        mockMvc.perform(post("/internal/recording/mediamtx/segments").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .headers(headers -> headers.setBasicAuth("mediamtx-recording", hookSecret, StandardCharsets.UTF_8))
                        .param("event", event).param("path", path).param("segmentPath", "/recordings/" + path + "/" + name)
                        .param("duration", String.valueOf(LENGTH.toSeconds())))
                .andExpect(status().is2xxSuccessful());
    }

    /** 병합 결과를 만들고 아직 확정하지 않은 때에 지운다. 그 결과가 확정되지 않고 버려지는 것까지 본다. */
    private void deleteWhileProcessing(Broadcast broadcast) throws Exception {
        CountDownLatch merged = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        doAnswer(open -> {
            PostprocessMedia.Work work = (PostprocessMedia.Work) open.callRealMethod();
            PostprocessMedia.Work paused = mock(PostprocessMedia.Work.class, delegatesTo(work));
            doAnswer(publish -> {
                String path = work.publish();
                merged.countDown();
                assertThat(resume.await(LONG.toSeconds(), TimeUnit.SECONDS)).as("처리를 재개한다").isTrue();
                return path;
            }).when(paused).publish();
            return paused;
        }).when(media).open(argThat(job -> job != null && job.broadcastId() == broadcast.id()), any());

        CompletableFuture<Void> round = CompletableFuture.runAsync(postprocess::tick);
        try {
            assertThat(merged.await(LONG.toSeconds(), TimeUnit.SECONDS)).as("병합을 마친다").isTrue();
            assertThat(statusOf(broadcast)).isEqualTo("PROCESSING");
            deleteReplay(broadcast).andExpect(status().isNoContent());
        } finally {
            resume.countDown();
            round.handle((done, failure) -> done).get(LONG.toSeconds(), TimeUnit.SECONDS); // 실패해도 끝날 때까지 기다린다
        }
        round.join();
        verify(media).deleteResult(argThat(job -> job.broadcastId() == broadcast.id()));
        assertThat(statusOf(broadcast)).isEqualTo("WITHHELD");
    }

    private void await(String what, Callable<Boolean> condition) throws Exception {
        long until = System.nanoTime() + LONG.toNanos();
        while (!condition.call()) {
            assertThat(System.nanoTime()).as(() -> what + ": " + jdbc.queryForList("SELECT * FROM recordings"))
                    .isLessThan(until);
            Thread.sleep(20);
        }
    }

    // ---- 확인 ----

    private int count(String sql, Broadcast broadcast) {
        return jdbc.queryForObject(sql, Integer.class, broadcast.id());
    }

    private long recordingOf(Broadcast broadcast) {
        return jdbc.queryForObject("SELECT id FROM recordings WHERE broadcast_id = ?", Long.class, broadcast.id());
    }

    private String statusOf(Broadcast broadcast) {
        return jdbc.queryForObject("SELECT status FROM recordings WHERE broadcast_id = ?", String.class, broadcast.id());
    }

    private ResultActions read(String path) throws Exception {
        return mockMvc.perform(get("/api/v1" + path));
    }

    private ResultActions ownerStatus(Broadcast broadcast) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcast.id() + "/recording/status")
                .with(TestAuthentications.member(owner)));
    }

    private ResultActions deleteAsOwner(String path) throws Exception {
        return mockMvc.perform(delete("/api/v1" + path).with(TestAuthentications.member(owner))
                .with(RealCsrf.token(RealCsrf.issue(mockMvc))));
    }

    private ResultActions deleteReplay(Broadcast broadcast) throws Exception {
        return deleteAsOwner("/recordings/" + recordingOf(broadcast));
    }

    private String playbackUrl(Broadcast broadcast) throws Exception {
        String body = read("/recordings/" + recordingOf(broadcast) + "/playback").andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$.url");
    }

    private HttpResponse<byte[]> play(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private List<String> objectsOf(Broadcast broadcast) throws Exception {
        return storage.list().stream().map(object -> object.key()).filter(key -> key.contains(broadcast.pathId())).toList();
    }

    private List<Path> filesOf(Broadcast broadcast) throws IOException {
        try (Stream<Path> found = Files.walk(ROOT)) {
            return found.filter(Files::isRegularFile).filter(file -> file.toString().contains(broadcast.pathId())).toList();
        }
    }

    /** 공개 조회와 새 재생 URL이 되고, 재생한 내용이 검증한 결과와 같으며, 유효한 결과와 객체가 하나씩이다. */
    private void assertPublishedOnce(Broadcast broadcast, int seconds, int segments) throws Exception {
        read("/recordings/" + recordingOf(broadcast)).andExpect(status().isOk())
                .andExpect(jsonPath("$.timeline.length()").value(segments));
        ownerStatus(broadcast).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        HttpResponse<byte[]> video = play(playbackUrl(broadcast));
        assertThat(video.statusCode()).isEqualTo(200);
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(video.body())))
                .isEqualTo(jdbc.queryForObject("SELECT sha256 FROM recording_results WHERE recording_id = ?", String.class,
                        recordingOf(broadcast)));
        assertThat(jdbc.queryForObject("SELECT duration_ms FROM recording_results WHERE recording_id = ?", Long.class,
                recordingOf(broadcast))).isBetween(seconds * 1000L - 200, seconds * 1000L + 200);
        assertThat(objectsOf(broadcast)).hasSize(1);
        await("공개한 뒤 병합 결과의 로컬 파일을 지운다", () -> filesOf(broadcast).stream()
                .noneMatch(file -> file.startsWith(ROOT.resolve("processed"))));
    }

    /** 공개 조회와 새 재생 URL은 물리 정리를 기다리지 않고 막힌다. */
    private void assertHidden(Broadcast broadcast) throws Exception {
        long recordingId = recordingOf(broadcast);
        read("/recordings/" + recordingId).andExpect(status().isNotFound());
        read("/recordings/" + recordingId + "/playback").andExpect(status().isNotFound());
    }

    private void assertPurged(Broadcast broadcast) throws Exception {
        await("파일과 객체를 정리한다", () -> count("SELECT count(*) FROM recordings WHERE broadcast_id = ? "
                + "AND purged_at IS NOT NULL", broadcast) == 1);
        assertThat(objectsOf(broadcast)).isEmpty();
        assertThat(filesOf(broadcast)).isEmpty();
    }

    // ---- 흐름 ----

    @Test
    void deletingTheBroadcastRemovesItsReplay() throws Exception {
        assertPublishedOnce(normal, 6, 1);
        String url = playbackUrl(normal);

        deleteAsOwner("/broadcasts/" + normal.id()).andExpect(status().isNoContent());

        assertHidden(normal);
        ownerStatus(normal).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        assertPurged(normal);
        assertThat(play(url).statusCode()).as("앞서 발급한 URL도 객체가 없어 재생할 수 없다").isEqualTo(404);
    }

    @Test
    void aReconnectedBroadcastBecomesOneReplayThatCanBeDeletedAlone() throws Exception {
        assertPublishedOnce(reconnected, 12, 2);

        deleteReplay(reconnected).andExpect(status().isNoContent());

        assertHidden(reconnected);
        ownerStatus(reconnected).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELETED"));
        read("/broadcasts/" + reconnected.id()).andExpect(status().isOk());
        assertPurged(reconnected);
        ownerStatus(reconnected).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELETED"));
    }

    @Test
    void aBroadcastWithoutAnySignalIsPublishedAndExpiresAfterThirtyDays() throws Exception {
        assertPublishedOnce(unannounced, 6, 1);

        Timestamp ended = Timestamp.from(Instant.now().minus(Duration.ofDays(30)));
        jdbc.update("UPDATE broadcasts SET started_at = ?, ended_at = ? WHERE id = ?", ended, ended, unannounced.id());
        jdbc.update("UPDATE recordings SET broadcast_ended_at = ? WHERE broadcast_id = ?", ended, unannounced.id());

        assertHidden(unannounced);
        ownerStatus(unannounced).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));
        assertPurged(unannounced);
        ownerStatus(unannounced).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));
    }

    @Test
    void aReplayInterruptedWhileProcessingIsPublishedOnce() throws Exception {
        assertPublishedOnce(restarted, 6, 1);
        assertThat(jdbc.queryForObject("SELECT failure_count FROM recordings WHERE broadcast_id = ?", Integer.class,
                restarted.id())).as("다시 처리했다").isEqualTo(1);
    }

    @Test
    void aReplayDeletedWhileProcessingIsNeverPublished() throws Exception {
        assertHidden(deletedMeanwhile);
        ownerStatus(deletedMeanwhile).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELETED"));
        assertPurged(deletedMeanwhile);

        postprocess.tick(); // 다음 회차도 다시 처리하거나 공개하지 않는다

        assertThat(statusOf(deletedMeanwhile)).isEqualTo("WITHHELD");
        assertThat(count("SELECT count(*) FROM recordings WHERE broadcast_id = ? AND published_at IS NOT NULL",
                deletedMeanwhile)).isZero();
        assertPurged(deletedMeanwhile);
        assertHidden(deletedMeanwhile);
    }
}
