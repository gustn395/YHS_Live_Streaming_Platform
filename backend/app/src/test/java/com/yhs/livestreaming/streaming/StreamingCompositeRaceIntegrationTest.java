package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yhs.livestreaming.broadcast.app.BroadcastAutoEndService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * ST-T027(ST-W16 몫, BRD-14): streaming 진입점끼리의 복합 경쟁을 실제 broadcast 전이·실제 PostgreSQL로 확인한다. 진입점은 송출 신호
 * Hook·종료 API·broadcast 자동 종료이고, MediaMTX Control API는 kick을 기록하는 가짜 HTTP 서버다. 확인 대상은 방송 상태·현재 세션과 함께
 * 송출 세션 상태와 실제 연결 종료(kick)다.
 *
 * <p>순서는 송출 확인 명령({@link BroadcastTransitionApi#confirmPublish})의 호출 앞(확인 트랜잭션 시작 전)과 커밋 뒤에서 latch로 멈춰
 * 강제한다(시간 대기로 순서를 정하지 않는다). 확인 트랜잭션 안(읽은 뒤·커밋 전)에 다른 전이가 끼어드는 구간은 broadcast 단독 경쟁(BC-T076)이
 * 본다. 마감은 {@code now < reconnectDeadlineAt} 판정(BC-D019)을 고정 Clock으로 넘긴다. broadcast 단독 경쟁(BC-T076),
 * Publish 인증·kick 중 신호와 종료의 경쟁(ST-T046, 가짜 broadcast), 마감 경계값(ST-T017), 대사와 신호의 경쟁(ST-T041)은 기존 테스트가
 * 보므로 여기서 다시 쓰지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class StreamingCompositeRaceIntegrationTest {

    private static final List<UUID> KICKED = new CopyOnWriteArrayList<>();
    private static final HttpServer MEDIA_SERVER = startMediaServer();
    private static final SettableClock CLOCK = new SettableClock();
    private static final long WAIT_SECONDS = 10;

    @DynamicPropertySource
    static void mediaMtx(DynamicPropertyRegistry registry) {
        registry.add("streaming.mediamtx.api-base-url", () -> "http://127.0.0.1:" + MEDIA_SERVER.getAddress().getPort());
    }

    @TestBean(name = "clock")
    private Clock clock;

    static Clock clock() {
        return CLOCK;
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private BroadcastAutoEndService autoEnd;
    @MockitoSpyBean
    private BroadcastTransitionApi transitions;
    @Value("${streaming.publish.auth-secret}")
    private String authSecret;

    private ExecutorService executor;
    /** 송출 확인이 멈춘 지점에 닿았다. */
    private CountDownLatch paused;
    /** 멈춘 송출 확인을 이어 간다. */
    private CountDownLatch resume;
    private String csrf;
    private long owner;
    private Instant t0;

    @BeforeEach
    void setUp() throws Exception {
        executor = Executors.newFixedThreadPool(2);
        paused = new CountDownLatch(1);
        resume = new CountDownLatch(1);
        t0 = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        CLOCK.fixed = t0;
        KICKED.clear();
        csrf = RealCsrf.issue(mockMvc);
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner27', 'x', 'owner27@example.com', "
                + "true, 'owner27', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        resume.countDown(); // 실패한 테스트가 멈춘 작업을 남기지 않게 한다
        executor.shutdown();
        assertThat(executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS)).as("작업 스레드 종료").isTrue();
        CLOCK.fixed = null;
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @AfterAll
    static void stopMediaServer() {
        MEDIA_SERVER.stop(0);
    }

    // ---- 재연결 ↔ 종료 ----

    /** 재연결 송출 확인보다 종료가 먼저 커밋됐다: 확인은 거부되고 새 세션은 LIVE를 만들지 못하며 그 연결은 끊긴다. */
    @Test
    void stopCommittedBeforeReconnectConfirmLeavesEndedAndCutsTheNewConnection() throws Exception {
        long id = interruptedBroadcast();
        Connected next = connecting(id);
        pauseConfirm(false);

        CompletableFuture<Integer> hook = async(() -> signal(id, "available", next.connection()));
        awaitPaused();
        MockHttpServletResponse stop = stop(id);
        resume.countDown();

        assertThat(hook.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(stop.getStatus()).isEqualTo(200);
        assertThat((Boolean) JsonPath.read(stop.getContentAsString(), "$.mediaStopped")).isTrue();
        assertThat(broadcastStatus(id)).isEqualTo("ENDED");
        assertThat(usedSessions(id)).doesNotContain(next.session()); // 재연결이 반영되지 않았다
        assertThat(sessionStatus(next.session())).isEqualTo("CLOSED"); // 종료가 CONNECTING을 끊고 닫았다(ST-D037)
        assertThat(KICKED).contains(next.connection());
    }

    /** 재연결 송출 확인이 먼저 커밋되고 종료가 이어졌다: 두 전이가 차례로 성공하고(정상 연속 전이) 새 연결은 끊긴다. */
    @Test
    void reconnectConfirmedThenStoppedAppliesBothTransitionsAndCutsTheNewConnection() throws Exception {
        long id = interruptedBroadcast();
        Connected next = connecting(id);
        pauseConfirm(true);

        CompletableFuture<Integer> hook = async(() -> signal(id, "available", next.connection()));
        awaitPaused(); // LIVE(새 세션)가 커밋됐고 streaming 세션은 아직 CONNECTING이다
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        MockHttpServletResponse stop = stop(id);
        resume.countDown();

        assertThat(hook.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(stop.getStatus()).isEqualTo(200);
        assertThat(broadcastStatus(id)).isEqualTo("ENDED");
        assertThat(usedSessions(id)).contains(next.session()); // 재연결도 반영됐다
        assertThat(activeSession(id)).isEqualTo(next.session());
        assertThat(sessionStatus(next.session())).isEqualTo("CLOSED"); // 종료가 닫은 세션을 ACTIVE로 되돌리지 않는다(ST-D037)
        assertThat(KICKED).contains(next.connection());
    }

    // ---- 재연결 ↔ 자동 종료 (마감, BC-D019·BC-D062) ----

    /** 송출 확인이 커밋되기 전에 마감이 지나 자동 종료가 먼저 커밋됐다: 확인은 거부되고 새 세션은 실패, 연결은 끊긴다. */
    @Test
    void autoEndBeforeReconnectConfirmRejectsTheNewSessionAndCutsItsConnection() throws Exception {
        long id = interruptedBroadcast();
        Instant deadline = deadline(id);
        Connected next = connecting(id);
        pauseConfirm(false);

        CompletableFuture<Integer> hook = async(() -> signal(id, "available", next.connection()));
        awaitPaused();
        CLOCK.fixed = deadline.plusSeconds(1);
        autoEnd.runOnce();
        assertThat(broadcastStatus(id)).isEqualTo("ENDED");
        resume.countDown();

        assertThat(hook.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("ENDED");
        assertThat(deadline(id)).isEqualTo(deadline); // 마감은 바뀌지 않는다
        assertThat(usedSessions(id)).doesNotContain(next.session());
        assertThat(sessionStatus(next.session())).isEqualTo("FAILED");
        assertThat(KICKED).containsExactly(next.connection());
    }

    /** 마감 전에 송출 확인이 커밋됐다: 그 뒤 마감 시각이 지나 자동 종료가 돌아도 LIVE는 끝나지 않고 새 세션은 ACTIVE가 된다. */
    @Test
    void reconnectConfirmedBeforeDeadlineIsNotEndedByAutoEndAfterTheDeadline() throws Exception {
        long id = interruptedBroadcast();
        Instant deadline = deadline(id);
        Connected next = connecting(id);
        CLOCK.fixed = deadline.minusMillis(1);
        pauseConfirm(true);

        CompletableFuture<Integer> hook = async(() -> signal(id, "available", next.connection()));
        awaitPaused();
        CLOCK.fixed = deadline.plusSeconds(1);
        autoEnd.runOnce();
        resume.countDown();

        assertThat(hook.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        assertThat(activeSession(id)).isEqualTo(next.session());
        assertThat(sessionStatus(next.session())).isEqualTo("ACTIVE");
        assertThat(KICKED).isEmpty();
    }

    // ---- 송출 확인 Hook ↔ 종료 (최초 시작) ----

    /** 최초 송출 확인이 커밋되기 전의 종료는 READY라 거부되고(409) 아무것도 바꾸지 않는다. 송출 확인은 그대로 LIVE를 만든다. */
    @Test
    void stopBeforeFirstConfirmIsRefusedAndChangesNothing() throws Exception {
        long id = readyBroadcast();
        Connected first = connecting(id);
        pauseConfirm(false);

        CompletableFuture<Integer> hook = async(() -> signal(id, "available", first.connection()));
        awaitPaused();
        MockHttpServletResponse stop = stop(id);
        assertThat(sessionStatus(first.session())).isEqualTo("CONNECTING");
        resume.countDown();

        assertThat(stop.getStatus()).isEqualTo(409);
        assertThat((String) JsonPath.read(stop.getContentAsString(), "$.code")).isEqualTo("STREAM_NOT_STOPPABLE");
        assertThat(hook.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        assertThat(activeSession(id)).isEqualTo(first.session());
        assertThat(sessionStatus(first.session())).isEqualTo("ACTIVE");
        assertThat(KICKED).isEmpty();
    }

    // ---- 옛 세션 Hook ↔ 새 세션 보호 ----

    /**
     * 재연결 송출 확인이 커밋되고 streaming 세션이 아직 ACTIVE가 되기 전에 옛 세션의 늦은 시작·끊김 신호가 왔다. 옛 신호는 새 LIVE를
     * 중단시키지 못하고 옛 연결만 끊으며, 새 세션은 ACTIVE가 된다.
     */
    @Test
    void lateSignalsOfTheOldSessionDuringNewConfirmDoNotTouchTheNewLive() throws Exception {
        long id = interruptedBroadcast();
        UUID oldConnection = oldConnectionOf(id);
        Connected next = connecting(id);
        pauseConfirm(true);

        CompletableFuture<Integer> hook = async(() -> signal(id, "available", next.connection()));
        awaitPaused();
        assertThat(signal(id, "unavailable", oldConnection)).isEqualTo(204);
        assertThat(signal(id, "available", oldConnection)).isEqualTo(204);
        resume.countDown();

        assertThat(hook.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(broadcastStatus(id)).isEqualTo("LIVE");
        assertThat(activeSession(id)).isEqualTo(next.session());
        assertThat(sessionStatus(next.session())).isEqualTo("ACTIVE");
        assertThat(KICKED).containsExactly(oldConnection); // 끝난 옛 세션의 송출만 끊는다(ST-D042)
    }

    // ---- 지원 ----

    private record Connected(UUID session, UUID connection) {
    }

    /** 송출 확인을 실제 호출 앞(false, 트랜잭션 시작 전) 또는 커밋 뒤(true)에서 멈춘다. 다른 진입점은 멈추지 않는다. */
    private void pauseConfirm(boolean afterCommit) {
        doAnswer(call -> {
            if (!afterCommit) {
                hold();
            }
            Object result = call.callRealMethod();
            if (afterCommit) {
                assertThat(result).isEqualTo(BroadcastTransitionResult.CHANGED);
                hold();
            }
            return result;
        }).when(transitions).confirmPublish(anyLong(), anyLong(), any());
    }

    private void hold() throws InterruptedException {
        paused.countDown();
        assertThat(resume.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("재개 신호").isTrue();
    }

    private void awaitPaused() throws InterruptedException {
        assertThat(paused.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("송출 확인이 멈춤 지점에 닿음").isTrue();
    }

    private <T> CompletableFuture<T> async(Work<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.run();
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        }, executor);
    }

    @FunctionalInterface
    private interface Work<T> {
        T run() throws Exception;
    }

    private long readyBroadcast() {
        return jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, created_at, "
                + "updated_at) VALUES (?, '제목', ?, 'READY', 0, ?, ?) RETURNING id", Long.class, owner,
                UUID.randomUUID().toString().replace("-", ""), at(-600), at(-600));
    }

    /** 옛 세션(끊겨 CLOSED)으로 LIVE였다가 60초 전에 중단됐고 마감은 120초 뒤다. */
    private long interruptedBroadcast() {
        long id = readyBroadcast();
        UUID old = UUID.randomUUID();
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) VALUES (?, ?, ?, "
                + "'CLOSED', ?, ?, ?, ?, ?, 2, ?, ?)", old, id, owner, UUID.randomUUID().toString(), hash(), at(-290),
                at(-500), at(-60), at(-590), at(-60));
        jdbc.update("INSERT INTO broadcast_stream_sessions (broadcast_id, stream_session_id, used_at) VALUES (?, ?, ?)",
                id, old, at(-500));
        jdbc.update("UPDATE broadcasts SET status = 'INTERRUPTED', active_stream_session_id = ?, started_at = ?, "
                + "interrupted_at = ?, reconnect_deadline_at = ? WHERE id = ?", old, at(-500), at(-60), at(120), id);
        return id;
    }

    /** Publish 인증을 통과해 연결을 기다리는 새 송출 세션. */
    private Connected connecting(long id) {
        UUID session = UUID.randomUUID();
        UUID connection = UUID.randomUUID();
        jdbc.update("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                + "credential_expires_at, version, created_at, updated_at) VALUES (?, ?, ?, 'CONNECTING', ?, ?, ?, 1, ?, ?)",
                session, id, owner, connection.toString(), hash(), at(290), at(-10), at(-5));
        return new Connected(session, connection);
    }

    private static String hash() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    private Timestamp at(long secondsFromT0) {
        return Timestamp.from(t0.plusSeconds(secondsFromT0));
    }

    private int signal(long id, String event, UUID connection) throws Exception {
        return mockMvc.perform(post("/internal/streaming/mediamtx/signals").header("Authorization", mediaMtxBasic())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("event=" + event + "&sourceType=webRTCSession&sourceId=" + connection
                                + "&path=live/" + pathOf(id)))
                .andReturn().getResponse().getStatus();
    }

    private MockHttpServletResponse stop(long id) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(post("/api/v1/broadcasts/" + id + "/stop")
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andReturn().getResponse();
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        return response;
    }

    private String mediaMtxBasic() {
        return "Basic " + Base64.getEncoder().encodeToString(("mediamtx:" + authSecret).getBytes(StandardCharsets.UTF_8));
    }

    private String pathOf(long id) {
        return jdbc.queryForObject("SELECT stream_path_id FROM broadcasts WHERE id = ?", String.class, id);
    }

    private UUID oldConnectionOf(long id) {
        return UUID.fromString(jdbc.queryForObject("SELECT s.connection_id FROM stream_sessions s JOIN broadcasts b ON "
                + "b.active_stream_session_id = s.id WHERE b.id = ?", String.class, id));
    }

    private String broadcastStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, id);
    }

    private UUID activeSession(long id) {
        return jdbc.queryForObject("SELECT active_stream_session_id FROM broadcasts WHERE id = ?", UUID.class, id);
    }

    private Instant deadline(long id) {
        return jdbc.queryForObject("SELECT reconnect_deadline_at FROM broadcasts WHERE id = ?", Timestamp.class, id)
                .toInstant();
    }

    private List<UUID> usedSessions(long id) {
        return jdbc.queryForList("SELECT stream_session_id FROM broadcast_stream_sessions WHERE broadcast_id = ?",
                UUID.class, id);
    }

    private String sessionStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM stream_sessions WHERE id = ?", String.class, id);
    }

    private static HttpServer startMediaServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v3/webrtc/sessions/kick/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                KICKED.add(UUID.fromString(path.substring(path.lastIndexOf('/') + 1)));
                write(exchange, 200, "{}");
            });
            server.createContext("/", exchange -> write(exchange, 404,
                    "{\"status\":\"error\",\"error\":\"session not found\"}"));
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void write(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        exchange.close();
    }

    /** 평소에는 시스템 시각이고, 테스트마다 기준 시각을 고정한 뒤 마감 전·후로 옮긴다. */
    private static final class SettableClock extends Clock {
        private volatile Instant fixed;

        @Override
        public Instant instant() {
            Instant value = fixed;
            return value != null ? value : Instant.now();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
