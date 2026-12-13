package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * ST-T028(ST-W09 몫): 송출 준비 Spec이 쿠키 그리고 CSRF 보안 요구사항·오류 응답과 함께 노출되고(G-D008), MediaMTX 내부 인증 경로는
 * API 문서에 없으며, 응답 스키마에 {@code streamPathId} 필드가 없다(ST-D022). 실제 응답은 StreamingStartApiIntegrationTest가 본다.
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class StreamingOpenApiIntegrationTest {

    private static final String PROBLEM = ".content['application/problem+json'].schema['$ref']";
    private static final String PROBLEM_REF = "#/components/schemas/ProblemDetail";

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"start", "reconnect"})
    void publishSpecRequiresCookieAndCsrfAndDocumentsResponses(String path) throws Exception {
        String operation = "$.paths['/api/v1/broadcasts/{id}/" + path + "'].post";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".tags[0]").value("Streaming"))
                .andExpect(jsonPath(operation + ".security.length()").value(1))
                .andExpect(jsonPath(operation + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(operation + ".security[0].csrfHeader").exists())
                .andExpect(jsonPath(operation + ".responses['201'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/StreamStartResponse"))
                .andExpect(jsonPath(operation + ".responses['201'].headers['Cache-Control']").exists())
                .andExpect(jsonPath(operation + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(operation + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(operation + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(operation + ".responses['409']" + PROBLEM).value(PROBLEM_REF));
    }

    @ParameterizedTest
    @ValueSource(strings = {"start", "reconnect"})
    void publishSpecDocumentsMediaServerOutage(String path) throws Exception { // ST-T023, ST-D043
        String outage = "$.paths['/api/v1/broadcasts/{id}/" + path + "'].post.responses['503']";
        String docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(outage + PROBLEM).value(PROBLEM_REF))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((String) JsonPath.read(docs, outage + ".description")).contains("MEDIA_SERVER_UNAVAILABLE");
    }

    @Test
    void reconnectSpecDistinguishesRefusals() throws Exception { // ST-D035
        String docs = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((String) JsonPath.read(docs,
                "$.paths['/api/v1/broadcasts/{id}/reconnect'].post.responses['409'].description"))
                .contains("STREAM_NOT_RECONNECTABLE", "STREAM_RECONNECT_EXPIRED", "STREAM_SESSION_IN_USE",
                        "STREAM_SESSION_CONFLICT");
    }

    @Test
    void stopSpecDocumentsResponsesAndLimits() throws Exception { // ST-D036
        String operation = "$.paths['/api/v1/broadcasts/{id}/stop'].post";
        String docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".security.length()").value(1))
                .andExpect(jsonPath(operation + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(operation + ".security[0].csrfHeader").exists())
                .andExpect(jsonPath(operation + ".responses.length()").value(6)) // 400(ID 범위 초과)은 ST-W16에서 추가
                .andExpect(jsonPath(operation + ".responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/StreamStopResponse"))
                .andExpect(jsonPath(operation + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(operation + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(operation + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(operation + ".responses['409']" + PROBLEM).value(PROBLEM_REF))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat((String) JsonPath.read(docs, operation + ".responses['409'].description"))
                .contains("STREAM_NOT_STOPPABLE", "STREAM_SESSION_CONFLICT");
        Map<String, Object> fields = JsonPath.read(docs, "$.components.schemas.StreamStopResponse.properties");
        assertThat(fields).containsOnlyKeys("broadcastId", "status", "mediaStopped");
        assertThat((String) JsonPath.read(docs,
                "$.components.schemas.StreamStopResponse.properties.mediaStopped.description"))
                .contains("보장하지 않는다");
    }

    @ParameterizedTest
    @CsvSource({"/stream, StreamPlaybackResponse", "/stream/status, StreamStatusResponse", "/viewers, ViewerCountResponse"})
    void publicReadSpecNeedsNoAuthentication(String path, String schema) throws Exception { // ST-W11 몫
        String operation = "$.paths['/api/v1/broadcasts/{id}" + path + "'].get";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".tags[0]").value("Streaming"))
                .andExpect(jsonPath(operation + ".security").doesNotExist())
                .andExpect(jsonPath(operation + ".responses.length()").value(3))
                .andExpect(jsonPath(operation + ".responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/" + schema))
                .andExpect(jsonPath(operation + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(operation + ".responses['404']" + PROBLEM).value(PROBLEM_REF));
    }

    @Test
    void publicReadSchemasHaveOnlyContractFieldsAndStateTheirLimits() throws Exception { // ST-D031·ST-D032
        String docs = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> playback = JsonPath.read(docs, "$.components.schemas.StreamPlaybackResponse.properties");
        assertThat(playback).containsOnlyKeys("broadcastId", "status", "playbackUrl");
        Map<String, Object> playbackUrl = JsonPath.read(docs,
                "$.components.schemas.StreamPlaybackResponse.properties.playbackUrl");
        assertThat(playbackUrl.get("type")).isEqualTo(List.of("string", "null")); // READY·ENDED는 null(OpenAPI 3.1)
        Map<String, Object> streamStatus = JsonPath.read(docs, "$.components.schemas.StreamStatusResponse.properties");
        assertThat(streamStatus).containsOnlyKeys("broadcastId", "status", "publishConfirmed");
        assertThat((String) JsonPath.read(docs,
                "$.components.schemas.StreamStatusResponse.properties.publishConfirmed.description"))
                .contains("보장하지 않는다");
    }

    @Test
    void viewerCountSchemaHasOnlyContractFieldsAndStatesItsMeaning() throws Exception { // ST-D045·ST-D047
        String docs = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> fields = JsonPath.read(docs, "$.components.schemas.ViewerCountResponse.properties");
        assertThat(fields).containsOnlyKeys("broadcastId", "viewerCount");
        Map<String, Object> count = JsonPath.read(docs, "$.components.schemas.ViewerCountResponse.properties.viewerCount");
        assertThat(count.get("type")).isEqualTo(List.of("integer", "null")); // 집계 불가는 null(OpenAPI 3.1)
        assertThat((String) count.get("description")).contains("사람 수가 아니다").contains("보장하지 않는다");
    }

    @Test
    void internalAuthPathIsNotDocumentedAndResponseHasNoStreamPathId() throws Exception {
        String docs = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> paths = JsonPath.read(docs, "$.paths");
        assertThat(paths.keySet()).noneMatch(path -> path.startsWith("/internal"));
        Map<String, Object> properties = JsonPath.read(docs, "$.components.schemas.StreamStartResponse.properties");
        assertThat(properties).containsOnlyKeys("broadcastId", "streamSessionId", "publishUrl", "publishCredential",
                "credentialExpiresAt");
        Map<String, Object> broadcast = JsonPath.read(docs, "$.components.schemas.BroadcastResponse.properties");
        assertThat(broadcast).doesNotContainKey("streamPathId");
    }
}
