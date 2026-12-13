package com.yhs.livestreaming.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * ST-T028(ST-W16 몫): 송출 제어·시청 공개 REST API 6개의 응답 계약과 생성된 OpenAPI 문서를 양방향으로 대조한다. 기대 목록의 근거는
 * 확정 정책·REST 계약(G-D003 오류 형식, G-D008 Spec, ST-D023·ST-D031·ST-D032·ST-D035·ST-D036·ST-D043·ST-D045, BC-D060)이다.
 * 각 응답이 실제로 나오는지는 API 통합 테스트가 보고, 연결은 test-spec ST-T028에 적는다. 이 클래스는 문서와 계약의 일치, 내부 API
 * 문서 제외, 문서에 없는 실제 응답이 생기지 않는 경로를 본다.
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class StreamingApiContractIntegrationTest {

    private static final String OPERATION_PATH = "/api/v1/broadcasts/{id}";
    /** 오류 코드 표기(G-D003): 대문자와 밑줄. 상태 이름(LIVE 등)은 밑줄이 없어 걸리지 않는다. */
    private static final Pattern ERROR_CODE = Pattern.compile("\\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\\b");
    private static final String OVERFLOW_ID = "99999999999999999999";

    /** 공개 API 6개: "METHOD 경로" → 상태 → 그 상태로 나가는 오류 코드(성공 응답은 빈 집합). */
    private static final Map<String, Map<String, Set<String>>> CONTRACT = contract();

    @Autowired
    private MockMvc mockMvc;

    private String docs;
    private String csrf;

    @BeforeEach
    void readDocs() throws Exception {
        docs = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        csrf = RealCsrf.issue(mockMvc);
    }

    @Test
    void streamingTagDocumentsExactlyTheSixPublicOperations() {
        Map<String, Map<String, Object>> paths = JsonPath.read(docs, "$.paths");
        Set<String> documented = new HashSet<>();
        paths.forEach((path, operations) -> operations.forEach((method, operation) -> {
            List<String> tags = JsonPath.read(operation, "$.tags");
            if (tags.contains("Streaming")) {
                documented.add(method.toUpperCase() + " " + path);
            }
        }));

        assertThat(documented).containsExactlyInAnyOrderElementsOf(CONTRACT.keySet());
    }

    @Test
    void internalMediaServerApisAreNotDocumented() {
        Map<String, Object> paths = JsonPath.read(docs, "$.paths");

        assertThat(paths.keySet()).doesNotContain("/internal/streaming/mediamtx/auth", "/internal/streaming/mediamtx/signals")
                .noneMatch(path -> path.startsWith("/internal"));
    }

    @Test
    void documentedResponseStatusesMatchTheContract() {
        CONTRACT.forEach((operation, responses) -> assertThat(documentedStatuses(operation))
                .as(operation).containsExactlyInAnyOrderElementsOf(responses.keySet()));
    }

    @Test
    void documentedErrorCodesMatchTheContract() {
        CONTRACT.forEach((operation, responses) -> responses.forEach((statusCode, codes) -> {
            String description = JsonPath.read(docs, responsePath(operation, statusCode) + ".description");
            assertThat(errorCodesIn(description)).as(operation + " " + statusCode).containsExactlyInAnyOrderElementsOf(codes);
        }));
    }

    /** 숫자 형식이지만 long 범위를 넘는 방송 ID: 인증·CSRF를 통과한 송출 제어 요청도 문서에 적힌 응답으로 끝나야 한다. */
    @ParameterizedTest
    @ValueSource(strings = {"start", "reconnect", "stop"})
    void overflowingIdOnControlApiAnswersWithADocumentedStatus(String action) throws Exception {
        String body = mockMvc.perform(post("/api/v1/broadcasts/" + OVERFLOW_ID + "/" + action)
                        .with(member(1L)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", "application/problem+json"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        String operation = "POST " + OPERATION_PATH + "/" + action;
        assertThat(documentedStatuses(operation)).contains("400");
        assertThat(CONTRACT.get(operation).get("400")).contains((String) JsonPath.read(body, "$.code"));
    }

    private Set<String> documentedStatuses(String operation) {
        Map<String, Object> responses = JsonPath.read(docs, operationPath(operation) + ".responses");
        return responses.keySet();
    }

    private static Set<String> errorCodesIn(String description) {
        Set<String> codes = new HashSet<>();
        Matcher matcher = ERROR_CODE.matcher(description);
        while (matcher.find()) {
            codes.add(matcher.group());
        }
        return codes;
    }

    private static String operationPath(String operation) {
        String[] parts = operation.split(" ", 2);
        return "$.paths['" + parts[1] + "']." + parts[0].toLowerCase();
    }

    private static String responsePath(String operation, String statusCode) {
        return operationPath(operation) + ".responses['" + statusCode + "']";
    }

    private static Map<String, Map<String, Set<String>>> contract() {
        // 인증·CSRF를 통과한 뒤 방송 ID가 long 범위를 넘으면 400(G-D003). 공개 조회와 같은 응답이다
        Map<String, Set<String>> controlCommon = Map.of("400", Set.of("COMMON_BAD_REQUEST"),
                "401", Set.of("AUTH_UNAUTHENTICATED"));
        Set<String> forbidden = Set.of("AUTH_ACCESS_DENIED", "AUTH_CSRF_INVALID");
        Set<String> notFound = Set.of("BROADCAST_NOT_FOUND");
        Set<String> outage = Set.of("MEDIA_SERVER_UNAVAILABLE");

        Map<String, Map<String, Set<String>>> contract = new LinkedHashMap<>();
        contract.put("POST " + OPERATION_PATH + "/start", merged(controlCommon, Map.of(
                "201", Set.of(), "403", forbidden, "404", notFound,
                "409", Set.of("STREAM_NOT_STARTABLE", "STREAM_SESSION_IN_USE", "STREAM_SESSION_CONFLICT"), // ST-D023
                "503", outage))); // ST-D043
        contract.put("POST " + OPERATION_PATH + "/reconnect", merged(controlCommon, Map.of(
                "201", Set.of(), "403", forbidden, "404", notFound,
                "409", Set.of("STREAM_NOT_RECONNECTABLE", "STREAM_RECONNECT_EXPIRED", "STREAM_SESSION_IN_USE",
                        "STREAM_SESSION_CONFLICT"), // ST-D035
                "503", outage)));
        contract.put("POST " + OPERATION_PATH + "/stop", merged(controlCommon, Map.of( // ST-D036, 비활성 소유자도 종료 가능(BC-D060)
                "200", Set.of(), "403", forbidden, "404", notFound,
                "409", Set.of("STREAM_NOT_STOPPABLE", "STREAM_SESSION_CONFLICT"))));
        Map<String, Set<String>> publicRead = Map.of( // ST-D031·ST-D032·ST-D045: 인증 없음
                "200", Set.of(), "400", Set.of("COMMON_BAD_REQUEST"), "404", notFound);
        contract.put("GET " + OPERATION_PATH + "/stream", publicRead);
        contract.put("GET " + OPERATION_PATH + "/stream/status", publicRead);
        contract.put("GET " + OPERATION_PATH + "/viewers", publicRead);
        return Map.copyOf(contract);
    }

    private static Map<String, Set<String>> merged(Map<String, Set<String>> common, Map<String, Set<String>> own) {
        Map<String, Set<String>> merged = new LinkedHashMap<>(common);
        merged.putAll(own);
        return merged;
    }
}
