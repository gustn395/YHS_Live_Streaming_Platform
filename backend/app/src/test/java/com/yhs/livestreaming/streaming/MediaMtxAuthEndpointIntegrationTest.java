package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * ST-T011·ST-T012: MediaMTX 외부 HTTP 인증 엔드포인트는 streaming 전용 보안 체인(POST 한 경로)에서 인증 요청 비밀(Basic)만 검사하고
 * 쿠키·CSRF 없이 판정까지 간다(ST-D019 (1)·(3)). 비밀이 없거나 틀리면 401(본문 없음), 판정 거부 403, 허용 204다. 같은 경로의 GET과 다른
 * 내부 경로는 global 체인(인증 필요)으로 간다. 로그에 비밀·자격증명이 남지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class MediaMtxAuthEndpointIntegrationTest {

    private static final String AUTH = "/internal/streaming/mediamtx/auth";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Value("${streaming.publish.auth-secret}")
    private String authSecret;
    @Value("${streaming.publish.api-secret}")
    private String apiSecret;

    private long owner;
    private long broadcastId;
    private String pathId;

    @BeforeEach
    void setUp() {
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        pathId = UUID.randomUUID().toString().replace("-", "");
        broadcastId = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, "
                + "created_at, updated_at) VALUES (?, '제목', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, pathId);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    // ---- 인증 요청 비밀 (ST-T011) ----

    @Test
    void missingAuthorizationIs401WithoutBody() throws Exception {
        mockMvc.perform(authRequest(apiBody(apiSecret)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrong-password", ""})
    void wrongSecretIs401(String password) throws Exception {
        mockMvc.perform(authRequest(apiBody(apiSecret)).header("Authorization", basic("mediamtx", password)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
    }

    @Test
    void wrongUserNameIs401() throws Exception {
        mockMvc.perform(authRequest(apiBody(apiSecret)).header("Authorization", basic("admin", authSecret)))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Basic !!!not-base64", "Basic bWVkaWFtdHg=", "Bearer x", "Basic"})
    void malformedAuthorizationIs401(String value) throws Exception {
        mockMvc.perform(authRequest(apiBody(apiSecret)).header("Authorization", value))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void apiSecretDoesNotPassAuthRequestCheck() throws Exception { // 방향별 비밀 분리
        mockMvc.perform(authRequest(apiBody(apiSecret)).header("Authorization", basic("mediamtx", apiSecret)))
                .andExpect(status().isUnauthorized());
    }

    // ---- 판정 (ST-T012) ----

    @Test
    void apiActionWithControlSecretIsAllowedWithoutCookieOrCsrf() throws Exception {
        mockMvc.perform(authorized(apiBody(apiSecret)))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
    }

    @Test
    void apiActionWithWrongControlSecretIs403() throws Exception {
        mockMvc.perform(authorized(apiBody(apiSecret + "x")))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));
    }

    @Test
    void unsupportedActionIs403() throws Exception {
        mockMvc.perform(authorized("{\"ip\":\"127.0.0.1\",\"action\":\"playback\",\"path\":\"live/" + pathId + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void malformedJsonIsNotAllowedAndDoesNotLogBody(CapturedOutput output) throws Exception {
        // 따옴표 없는 값은 JSON 파서 오류 메시지에 그대로 인용될 수 있다. 응답은 2xx가 아니고 로그·응답에 값이 남지 않아야 한다
        String marker = "leakmarker" + UUID.randomUUID().toString().replace("-", "");

        String response = mockMvc.perform(authorized("{\"action\":\"publish\",\"token\":" + marker + "}"))
                .andExpect(status().is4xxClientError())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(response).doesNotContain(marker);
        assertThat(output.getAll()).doesNotContain(marker);
    }

    @Test
    void publishOfferConsumesCredentialOnceThroughRealStack(CapturedOutput output) throws Exception {
        String credential = startStream();
        String connection = UUID.randomUUID().toString();

        mockMvc.perform(authorized(publishBody(credential, connection))).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT status FROM stream_sessions WHERE broadcast_id = ?", String.class,
                broadcastId)).isEqualTo("CONNECTING");
        assertThat(jdbc.queryForObject("SELECT connection_id FROM stream_sessions WHERE broadcast_id = ?", String.class,
                broadcastId)).isEqualTo(connection);
        mockMvc.perform(authorized(publishBody(credential, UUID.randomUUID().toString())))
                .andExpect(status().isForbidden());
        assertThat(output.getAll()).doesNotContain(credential).doesNotContain(authSecret).doesNotContain(apiSecret);
    }

    @Test
    void readIsDeniedForReadyAndAllowedForLive() throws Exception {
        String read = "{\"ip\":\"192.168.0.30\",\"action\":\"read\",\"path\":\"live/" + pathId + "\",\"protocol\":\"webrtc\"}";
        mockMvc.perform(authorized(read)).andExpect(status().isForbidden());

        jdbc.update("UPDATE broadcasts SET status = 'LIVE', active_stream_session_id = ?, started_at = now() WHERE id = ?",
                UUID.randomUUID(), broadcastId);

        mockMvc.perform(authorized(read)).andExpect(status().isNoContent());
    }

    // ---- 전용 체인 범위 (ST-D019 (1)) ----

    @Test
    void getOnAuthPathFallsBackToGlobalChain() throws Exception {
        mockMvc.perform(get(AUTH).header("Authorization", basic("mediamtx", authSecret)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"));
    }

    @Test
    void otherInternalPathFallsBackToGlobalChain() throws Exception {
        mockMvc.perform(post(AUTH + "/x").header("Authorization", basic("mediamtx", authSecret))
                        .contentType(MediaType.APPLICATION_JSON).content(apiBody(apiSecret)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_CSRF_INVALID"));
    }

    private String startStream() throws Exception {
        String csrf = RealCsrf.issue(mockMvc);
        String body = mockMvc.perform(post("/api/v1/broadcasts/" + broadcastId + "/start").with(member(owner))
                        .with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$.publishCredential");
    }

    private String publishBody(String credential, String id) {
        return "{\"ip\":\"192.168.0.20\",\"user\":\"\",\"password\":\"\",\"token\":\"" + credential
                + "\",\"action\":\"publish\",\"path\":\"live/" + pathId + "\",\"protocol\":\"webrtc\",\"id\":\"" + id
                + "\",\"query\":\"\",\"userAgent\":\"test\"}";
    }

    private static String apiBody(String password) {
        return "{\"ip\":\"127.0.0.1\",\"user\":\"yhs-backend\",\"password\":\"" + password
                + "\",\"token\":\"\",\"action\":\"api\",\"path\":\"\",\"protocol\":\"\",\"id\":null,\"query\":\"\"}";
    }

    private MockHttpServletRequestBuilder authorized(String body) {
        return authRequest(body).header("Authorization", basic("mediamtx", authSecret));
    }

    private static MockHttpServletRequestBuilder authRequest(String body) {
        return post(AUTH).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String basic(String user, String password) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
    }
}
