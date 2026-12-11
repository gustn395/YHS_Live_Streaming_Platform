package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.streaming.app.StreamSessionRepository;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;

/**
 * 송출 신호 수신 API(ST-D025~ST-D028)를 실제 broadcast·PostgreSQL과 함께 확인한다. ST-T007(LIVE 전이), ST-T008(중단), ST-T009(중복),
 * ST-T010(역전·과거 세션·커밋 경쟁), ST-T011·ST-T012(비밀·전용 체인 범위), ST-T041(실패 뒤 재전송).
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class MediaMtxSignalEndpointIntegrationTest {

    private static final String SIGNALS = "/internal/streaming/mediamtx/signals";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ApplicationEvents events;
    /** 대체하지 않는다. 실패·경쟁을 만들 때만 그 호출을 가로챈다. */
    @MockitoSpyBean
    private BroadcastTransitionApi transitions;
    @MockitoSpyBean
    private StreamSessionRepository sessions;
    @Value("${streaming.publish.auth-secret}")
    private String authSecret;
    @Value("${streaming.publish.api-secret}")
    private String apiSecret;

    private long owner;
    private long broadcastId;
    private String pathId;
    private UUID session;
    private String connection;

    @BeforeEach
    void setUp() {
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        pathId = UUID.randomUUID().toString().replace("-", "");
        broadcastId = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '제목', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, pathId);
        connection = UUID.randomUUID().toString();
        session = connecting(connection, "a");
    }

    @AfterEach
    void cleanUp() {
        reset(transitions, sessions);
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private UUID connecting(String connectionId, String hashChar) {
        UUID id = UUID.randomUUID();
        StreamSession created = StreamSession.prepare(id, broadcastId, owner, hashChar.repeat(64),
                Instant.now().plusSeconds(300));
        created.markConnecting(connectionId);
        sessions.saveAndFlush(created);
        return id;
    }

    // ---- 상태 전이 (ST-T007·ST-T008) ----

    @Test
    void publishStartMakesLiveAndPublishLossMakesInterrupted() throws Exception {
        assertThat(send("available")).isEqualTo(204);
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(jdbc.queryForObject("SELECT active_stream_session_id FROM broadcasts WHERE id = ?", UUID.class,
                broadcastId)).isEqualTo(session);
        assertThat(sessionStatus(session)).isEqualTo("ACTIVE");

        assertThat(send("unavailable")).isEqualTo(204);
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(sessionStatus(session)).isEqualTo("CLOSED");
    }

    @Test
    void publishLossAfterExplicitEndKeepsEnded() throws Exception {
        send("available");
        transitions.end(broadcastId, owner);

        assertThat(send("unavailable")).isEqualTo(204);

        assertThat(broadcastStatus()).isEqualTo("ENDED");
        assertThat(sessionStatus(session)).isEqualTo("CLOSED");
        assertThat(events.stream(BroadcastInterruptedEvent.class)).isEmpty();
    }

    @Test
    void refusedPublishFailsOnlyTheSession() throws Exception {
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", owner);

        assertThat(send("available")).isEqualTo(204);

        assertThat(broadcastStatus()).isEqualTo("READY");
        assertThat(sessionStatus(session)).isEqualTo("FAILED");
    }

    // ---- 중복 (ST-T009) ----

    @Test
    void duplicateSignalsChangeStateAndEmitEventOnce() throws Exception {
        for (String event : new String[] {"available", "available", "unavailable", "unavailable"}) {
            assertThat(send(event)).isEqualTo(204);
        }
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(events.stream(BroadcastStartedEvent.class)).hasSize(1);
        assertThat(events.stream(BroadcastInterruptedEvent.class)).hasSize(1);
    }

    // ---- 역전·과거 세션 (ST-T010) ----

    @Test
    void lateStartAfterLossDoesNotMakeLive() throws Exception {
        assertThat(send("unavailable")).isEqualTo(204);
        assertThat(send("available")).isEqualTo(204);

        assertThat(broadcastStatus()).isEqualTo("READY");
        assertThat(sessionStatus(session)).isEqualTo("FAILED");
        assertThat(events.stream(BroadcastStartedEvent.class)).isEmpty();
    }

    @Test
    void oldSessionSignalsDoNotTouchReconnectedBroadcast() throws Exception {
        send("available");
        send("unavailable");
        String newConnection = UUID.randomUUID().toString();
        UUID newSession = connecting(newConnection, "b");
        assertThat(send("available", newConnection)).isEqualTo(204);
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        assertThat(send("unavailable")).isEqualTo(204);
        assertThat(send("available")).isEqualTo(204);

        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(sessionStatus(newSession)).isEqualTo("ACTIVE");
    }

    // ---- 커밋 경쟁 (ST-T010) ----

    @Test
    void lossHandledBeforeConfirmCommitsIsCompensated() throws Exception {
        // 시작 쪽이 CONNECTING을 본 뒤, 송출 확인이 커밋되기 전에 끊김이 끝까지 처리된다
        doAnswer(call -> {
            assertThat(send("unavailable")).isEqualTo(204);
            return call.callRealMethod();
        }).when(transitions).confirmPublish(anyLong(), anyLong(), any());

        assertThat(send("available")).isEqualTo(204);

        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(sessionStatus(session)).isEqualTo("FAILED");
    }

    @Test
    void lossHandledAfterConfirmCommitsButBeforeRecheckInterrupts() throws Exception {
        CountDownLatch confirmed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            confirmed.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return result;
        }).when(transitions).confirmPublish(anyLong(), anyLong(), any());

        CompletableFuture<Integer> start = async(() -> send("available"));
        assertThat(confirmed.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(send("unavailable")).isEqualTo(204);
        release.countDown();

        assertThat(start.get(10, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(sessionStatus(session)).isEqualTo("FAILED");
    }

    @RepeatedTest(10)
    void concurrentStartAndLossNeverLeaveLive() throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        CompletableFuture<Integer> start = async(() -> sendUntilSettled(go, "available"));
        CompletableFuture<Integer> loss = async(() -> sendUntilSettled(go, "unavailable"));
        go.countDown();

        assertThat(start.get(20, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(loss.get(20, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(broadcastStatus()).isIn("READY", "INTERRUPTED");
        assertThat(sessionStatus(session)).isIn("FAILED", "CLOSED");
    }

    // ---- 실패 뒤 재전송 (ST-T041) ----

    @Test
    void activeSaveFailureAfterConfirmCommitIsFinishedByResend() throws Exception {
        doThrow(new DataAccessResourceFailureException("down")).doCallRealMethod().when(sessions).saveAndFlush(any());

        assertThat(send("available")).isEqualTo(503);
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(sessionStatus(session)).isEqualTo("CONNECTING");

        assertThat(send("available")).isEqualTo(204);
        assertThat(sessionStatus(session)).isEqualTo("ACTIVE");
        assertThat(events.stream(BroadcastStartedEvent.class)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interruptFailureAfterSessionEndIsFinishedByResend(boolean exception) throws Exception {
        send("available");
        failInterruptOnce(exception);

        assertThat(send("unavailable")).isEqualTo(503);
        assertThat(sessionStatus(session)).isEqualTo("CLOSED");
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        assertThat(send("unavailable")).isEqualTo(204);
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void compensationFailureIsFinishedByResendOfStartSignal(boolean exception) throws Exception {
        doAnswer(call -> {
            assertThat(send("unavailable")).isEqualTo(204);
            failInterruptOnce(exception); // 이 다음 중단 명령(시작 쪽 보상)만 실패한다
            return call.callRealMethod();
        }).doCallRealMethod().when(transitions).confirmPublish(anyLong(), anyLong(), any());

        assertThat(send("available")).isEqualTo(503);
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        assertThat(send("available")).isEqualTo(204);
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(events.stream(BroadcastStartedEvent.class)).hasSize(1);
    }

    @Test
    void resentLossOfFailedSessionInterruptsAgain() throws Exception {
        // 끊김이 먼저 처리돼 세션은 FAILED, 시작 쪽 보상은 실패해 방송이 LIVE로 남은 상태에서 끊김 신호가 다시 온다
        doAnswer(call -> {
            assertThat(send("unavailable")).isEqualTo(204);
            failInterruptOnce(true);
            return call.callRealMethod();
        }).doCallRealMethod().when(transitions).confirmPublish(anyLong(), anyLong(), any());
        assertThat(send("available")).isEqualTo(503);
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(sessionStatus(session)).isEqualTo("FAILED");

        assertThat(send("unavailable")).isEqualTo(204);

        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    // ---- 거부 뒤 정리 (ST-T041, ST-D027 보완) ----

    @Test
    void refusalAfterPartialSuccessInterruptsTheSameSession() throws Exception {
        confirmedButNotActive();
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", owner);

        assertThat(send("available")).isEqualTo(204);

        assertThat(sessionStatus(session)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
        assertThat(events.stream(BroadcastInterruptedEvent.class)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interruptFailureAfterRefusalIsFinishedByResend(boolean exception) throws Exception {
        confirmedButNotActive();
        jdbc.update("UPDATE members SET account_status = 'DISABLED' WHERE id = ?", owner);
        failInterruptOnce(exception);

        assertThat(send("available")).isEqualTo(503);
        assertThat(sessionStatus(session)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("LIVE");

        assertThat(send("available")).isEqualTo(204);
        assertThat(broadcastStatus()).isEqualTo("INTERRUPTED");
    }

    @Test
    void refusalKeepsEndedBroadcast() throws Exception {
        confirmedButNotActive();
        transitions.end(broadcastId, owner);

        assertThat(send("available")).isEqualTo(204);

        assertThat(sessionStatus(session)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("ENDED");
        assertThat(events.stream(BroadcastInterruptedEvent.class)).isEmpty();
    }

    @Test
    void refusalDoesNotInterruptAnotherSessionsLive() throws Exception {
        send("available");
        // started_at은 JVM 시계, now()는 DB 시계라 DB가 조금 늦으면 시각 순서 제약에 걸린다
        jdbc.update("UPDATE stream_sessions SET status = 'CLOSED', ended_at = GREATEST(now(), started_at) WHERE id = ?", session);
        String other = UUID.randomUUID().toString();
        UUID refused = connecting(other, "b");

        assertThat(send("available", other)).isEqualTo(204);

        assertThat(sessionStatus(refused)).isEqualTo("FAILED");
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(jdbc.queryForObject("SELECT active_stream_session_id FROM broadcasts WHERE id = ?", UUID.class,
                broadcastId)).isEqualTo(session);
    }

    /** 송출 확인은 커밋됐지만(LIVE) 세션 ACTIVE 저장이 실패한 상태를 만든다. */
    private void confirmedButNotActive() throws Exception {
        doThrow(new DataAccessResourceFailureException("down")).doCallRealMethod().when(sessions).saveAndFlush(any());
        assertThat(send("available")).isEqualTo(503);
        assertThat(broadcastStatus()).isEqualTo("LIVE");
        assertThat(sessionStatus(session)).isEqualTo("CONNECTING");
    }

    // ---- 세션 식별 ----

    @Test
    void unknownConnectionIs204ButLookupFailureIs503() throws Exception {
        assertThat(send("available", UUID.randomUUID().toString())).isEqualTo(204);

        doThrow(new DataAccessResourceFailureException("down")).when(sessions).findByConnectionId(anyString());
        assertThat(send("available")).isEqualTo(503);

        assertThat(broadcastStatus()).isEqualTo("READY");
        assertThat(sessionStatus(session)).isEqualTo("CONNECTING");
    }

    @Test
    void ambiguousConnectionIs409AndChangesNothing() throws Exception {
        jdbc.update("UPDATE stream_sessions SET status = 'FAILED', ended_at = now() WHERE id = ?", session);
        UUID duplicate = connecting(connection, "b");

        assertThat(send("available")).isEqualTo(409);
        assertThat(send("unavailable")).isEqualTo(409);

        assertThat(broadcastStatus()).isEqualTo("READY");
        assertThat(sessionStatus(duplicate)).isEqualTo("CONNECTING");
    }

    // ---- 요청 검증 (ST-T011) ----

    @ParameterizedTest
    @CsvSource({"event,ready", "sourceType,rtspSession", "sourceId,not-a-uuid", "path,live/x",
            "path,live/ffffffffffffffffffffffffffffffff"})
    void invalidSignalIs400(String name, String value) throws Exception {
        MockHttpServletRequestBuilder request = post(SIGNALS).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .header("Authorization", basic("mediamtx", authSecret));
        param(request, "event", "available", name, value);
        param(request, "sourceType", "webRTCSession", name, value);
        param(request, "sourceId", connection, name, value);
        param(request, "path", "live/" + pathId, name, value);

        mockMvc.perform(request).andExpect(status().isBadRequest());

        assertThat(sessionStatus(session)).isEqualTo("CONNECTING");
        assertThat(broadcastStatus()).isEqualTo("READY");
    }

    @Test
    void missingParametersAre400() throws Exception {
        mockMvc.perform(post(SIGNALS).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("Authorization", basic("mediamtx", authSecret)))
                .andExpect(status().isBadRequest());
    }

    // ---- 비밀·전용 체인 (ST-T011·ST-T012) ----

    @Test
    void missingOrWrongSecretIs401AndChangesNothing() throws Exception {
        mockMvc.perform(signal("available", connection)).andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
        for (String header : new String[] {basic("mediamtx", "wrong"), basic("admin", authSecret),
                basic("mediamtx", apiSecret)}) {
            mockMvc.perform(signal("available", connection).header("Authorization", header))
                    .andExpect(status().isUnauthorized()).andExpect(content().string(""));
        }
        assertThat(sessionStatus(session)).isEqualTo("CONNECTING");
        assertThat(broadcastStatus()).isEqualTo("READY");
    }

    @Test
    void otherMethodAndSubPathFallBackToGlobalChain() throws Exception {
        mockMvc.perform(get(SIGNALS).header("Authorization", basic("mediamtx", authSecret)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
        mockMvc.perform(post(SIGNALS + "/x").header("Authorization", basic("mediamtx", authSecret)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
    }

    @Test
    void secretsAndIdentifiersAreNotLogged(CapturedOutput output) throws Exception {
        send("available");
        failInterruptOnce(true);
        send("unavailable");
        mockMvc.perform(signal("available", connection).header("Authorization", basic("mediamtx", "wrong")));

        assertThat(output.getAll()).doesNotContain(authSecret).doesNotContain(apiSecret)
                .doesNotContain(basic("mediamtx", authSecret)).doesNotContain(connection);
    }

    private void failInterruptOnce(boolean exception) {
        if (exception) {
            doThrow(new DataAccessResourceFailureException("down")).doCallRealMethod()
                    .when(transitions).interrupt(anyLong(), any());
        } else {
            doReturn(BroadcastTransitionResult.CONFLICT).doCallRealMethod()
                    .when(transitions).interrupt(anyLong(), any());
        }
    }

    private int send(String event) throws Exception {
        return send(event, connection);
    }

    private int send(String event, String connectionId) throws Exception {
        return mockMvc.perform(signal(event, connectionId).header("Authorization", basic("mediamtx", authSecret)))
                .andReturn().getResponse().getStatus();
    }

    /** Hook 스크립트처럼 503이면 다시 보낸다(최대 10회). */
    private int sendUntilSettled(CountDownLatch go, String event) throws Exception {
        assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
        int code = 503;
        for (int i = 0; i < 10 && code == 503; i++) {
            code = send(event);
        }
        return code;
    }

    private MockHttpServletRequestBuilder signal(String event, String connectionId) {
        return post(SIGNALS).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("event=" + event + "&sourceType=webRTCSession&sourceId=" + connectionId + "&path=live/" + pathId);
    }

    private static void param(MockHttpServletRequestBuilder request, String name, String normal, String changed,
                              String value) {
        request.param(name, name.equals(changed) ? value : normal);
    }

    private String broadcastStatus() {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, broadcastId);
    }

    private String sessionStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM stream_sessions WHERE id = ?", String.class, id);
    }

    private static CompletableFuture<Integer> async(Callable<Integer> task) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return task.call();
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    private static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }
}
