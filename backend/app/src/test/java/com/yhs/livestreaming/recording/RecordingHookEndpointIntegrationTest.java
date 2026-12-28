package com.yhs.livestreaming.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.recording.app.RecordingRepository;
import com.yhs.livestreaming.recording.domain.CloseEvidence;
import com.yhs.livestreaming.recording.domain.BoundaryState;
import com.yhs.livestreaming.recording.domain.Recording;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * 녹화 Hook 수신 API(RC-D015·RC-D028)를 실제 broadcast·PostgreSQL·파일과 함께 확인한다. RC-T002·RC-T003·RC-T008의 연결 몫이다. 검사
 * 실행기는 꺼져 있다. 신규 제한 기준을 아주 크게 두어 실행하는 PC의 여유 용량과 관계없이 신규 제한 상태로 만든다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class RecordingHookEndpointIntegrationTest {

    private static final String HOOK = "/internal/recording/mediamtx/segments";
    private static final String NAME = "2026-12-27_09-00-00-000001_Z.mp4";

    @TempDir
    static Path root;

    @DynamicPropertySource
    static void recordingRoot(DynamicPropertyRegistry registry) {
        registry.add("recording.root", root::toString);
        registry.add("recording.admission-threshold-bytes", () -> Long.MAX_VALUE);
        registry.add("recording.stop-threshold-bytes", () -> 1);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private RecordingRepository recordings;
    @Value("${recording.hook-secret}")
    private String hookSecret;
    @Value("${streaming.publish.auth-secret}")
    private String streamingSecret;
    @Value("${streaming.publish.api-secret}")
    private String apiSecret;

    private String pathId;
    private long broadcastId;

    @BeforeEach
    void setUp() throws IOException {
        long owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, "
                + "role, account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', "
                + "'owner@example.com', true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        pathId = UUID.randomUUID().toString().replace("-", "");
        broadcastId = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '제목', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, pathId);
        Path directory = Files.createDirectories(root.resolve("live").resolve(pathId));
        Files.write(directory.resolve(NAME), new byte[9]);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM recording_segments");
        jdbc.update("DELETE FROM recordings");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private static String basic(String user, String secret) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    private int send(String authorization, String event, String file) throws Exception {
        var request = post(HOOK).contentType(MediaType.APPLICATION_FORM_URLENCODED).param("path", "live/" + pathId)
                .param("segmentPath", "/recordings/live/" + pathId + "/" + file).param("duration", "10.02");
        if (event != null) {
            request.param("event", event);
        }
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mockMvc.perform(request).andExpect(content().string("")).andReturn().getResponse().getStatus();
    }

    private int send(String event) throws Exception {
        return send(basic("mediamtx-recording", hookSecret), event, NAME);
    }

    /** 스키마 제약에 맞게 시작된 방송으로 바꾼다. */
    private void ended() {
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', active_stream_session_id = ?, started_at = now(), "
                + "ended_at = now() WHERE id = ?", UUID.randomUUID(), broadcastId);
    }

    @Test
    void registersTheFileOnce() throws Exception {
        assertThat(send("create")).as("아직 READY").isEqualTo(503);
        ended();

        assertThat(send("create")).isEqualTo(204);
        assertThat(send("complete")).isEqualTo(204);
        assertThat(send("complete")).isEqualTo(204);

        Recording recording = recordings.findByBroadcastId(broadcastId).orElseThrow();
        assertThat(recording.getStreamPathId()).isEqualTo(pathId);
        assertThat(recordings.findSegments(recording.getId())).singleElement().satisfies(segment -> {
            assertThat(segment.getCloseEvidence()).isEqualTo(CloseEvidence.HOOK);
            assertThat(segment.getDurationMs()).isEqualTo(10_020);
            assertThat(segment.getSizeBytes()).isEqualTo(9);
        });
    }

    @Test
    void acceptsOnlyTheRecordingSecret() throws Exception {
        ended();

        assertThat(send(null, "create", NAME)).isEqualTo(401);
        assertThat(send("Bearer x", "create", NAME)).isEqualTo(401);
        assertThat(send(basic("mediamtx-recording", "wrong"), "create", NAME)).isEqualTo(401);
        assertThat(send(basic("mediamtx", hookSecret), "create", NAME)).isEqualTo(401);
        assertThat(send(basic("mediamtx", streamingSecret), "create", NAME)).isEqualTo(401);
        assertThat(send(basic("mediamtx-recording", streamingSecret), "create", NAME)).isEqualTo(401);
        assertThat(send(basic("yhs-backend", apiSecret), "create", NAME)).isEqualTo(401);
        assertThat(recordings.findByBroadcastId(broadcastId)).isEmpty();
    }

    @Test
    void recordingSecretDoesNotOpenStreamingHooks() throws Exception {
        for (String path : new String[] {"/internal/streaming/mediamtx/signals", "/internal/streaming/mediamtx/auth"}) {
            for (String user : new String[] {"mediamtx", "mediamtx-recording"}) {
                mockMvc.perform(post(path).contentType(MediaType.APPLICATION_FORM_URLENCODED).param("event", "available")
                        .header("Authorization", basic(user, hookSecret))).andExpect(status().isUnauthorized());
            }
        }
    }

    @Test
    void otherMethodsAndPathsStayBehindTheGlobalChain() throws Exception {
        mockMvc.perform(get(HOOK).header("Authorization", basic("mediamtx-recording", hookSecret)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/recording/mediamtx/other").header("Authorization",
                basic("mediamtx-recording", hookSecret))).andExpect(status().isUnauthorized());
    }

    @Test
    void refusesUnknownEventsAndForeignPaths(CapturedOutput output) throws Exception {
        ended();

        assertThat(send(null)).isEqualTo(400);
        assertThat(send("delete")).isEqualTo(400);
        assertThat(send(basic("mediamtx-recording", hookSecret), "create", "../../secret_Z.mp4")).isEqualTo(400);
        jdbc.update("UPDATE broadcasts SET stream_path_id = ? WHERE id = ?", "f".repeat(32), broadcastId);
        assertThat(send("create")).as("방송 없음").isEqualTo(404);

        assertThat(recordings.findByBroadcastId(broadcastId)).isEmpty();
        assertThat(output.getAll()).doesNotContain(hookSecret, "secret_Z.mp4");
    }

    @Test
    void missingFileIsRetried() throws Exception {
        ended();

        assertThat(send(basic("mediamtx-recording", hookSecret), "complete", "2026-12-27_09-00-00-000009_Z.mp4"))
                .isEqualTo(503);
    }

    /** 신규 제한 중인데 시작 시각을 믿을 수 없으면 멈추기만 하고 녹화 불가로 확정하지 않는다(RC-D035). */
    @Test
    void undecidableStartDuringTheBlockIsStoppedButNotFinal() throws Exception {
        ended();
        String future = "2099-01-01_00-00-00-000000_Z.mp4";
        Path directory = root.resolve("live").resolve(pathId);
        Files.move(directory.resolve(NAME), directory.resolve(future));

        assertThat(send(basic("mediamtx-recording", hookSecret), "create", future)).isEqualTo(204);

        Recording recording = recordings.findByBroadcastId(broadcastId).orElseThrow();
        assertThat(recording.isAdmitted()).isFalse();
        assertThat(recording.getStopReason()).isEqualTo(StopReason.DISK_LOW);
        assertThat(recording.getBoundaryState()).isEqualTo(BoundaryState.UNDETERMINED);
        assertThat(recordings.findSegments(recording.getId())).extracting(RecordingSegment::isClosed)
                .containsExactly(false);
    }
}
