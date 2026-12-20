package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/**
 * BC-T031·BC-T032(BC-W02 범위): 방송 생성·상세·내 방송 Spec의 상태 Enum·응답·오류·보안 요구사항이 실제 동작과 맞는다(G-D008).
 * 실제 응답은 BroadcastApiIntegrationTest가 확인한다.
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class BroadcastOpenApiIntegrationTest {

    private static final String CREATE = "$.paths['/api/v1/broadcasts'].post";
    private static final String DETAIL = "$.paths['/api/v1/broadcasts/{id}'].get";
    private static final String MINE = "$.paths['/api/v1/broadcasts/me'].get";
    private static final String LIST = "$.paths['/api/v1/broadcasts'].get";
    private static final String UPDATE = "$.paths['/api/v1/broadcasts/{id}'].patch";
    private static final String DELETE = "$.paths['/api/v1/broadcasts/{id}'].delete";
    private static final String PROBLEM = ".content['application/problem+json'].schema['$ref']";
    private static final String PROBLEM_REF = "#/components/schemas/ProblemDetail";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void mutationSpecsRequireCookieAndCsrfAndDocumentConflicts() throws Exception {
        for (String operation : List.of(UPDATE, DELETE)) {
            mockMvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(operation + ".security.length()").value(1))
                    .andExpect(jsonPath(operation + ".security[0].accessTokenCookie").exists())
                    .andExpect(jsonPath(operation + ".security[0].csrfHeader").exists())
                    .andExpect(jsonPath(operation + ".responses['204'].content").doesNotExist())
                    .andExpect(jsonPath(operation + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                    .andExpect(jsonPath(operation + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                    .andExpect(jsonPath(operation + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                    .andExpect(jsonPath(operation + ".responses['409']" + PROBLEM).value(PROBLEM_REF));
        }
    }

    @Test
    void updateSpecRequiresTitleAndExplainsDescriptionDeletion() throws Exception {
        String docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(UPDATE + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath("$.components.schemas.BroadcastUpdateRequest.properties.ownerId").doesNotExist())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> required = JsonPath.read(docs, "$.components.schemas.BroadcastUpdateRequest.required");
        assertThat(required).contains("title").doesNotContain("description");
        String description = JsonPath.read(docs, "$.components.schemas.BroadcastUpdateRequest.properties.description.description");
        assertThat(description).contains("생략", "null", "공백", "삭제");
    }

    @Test
    void createSpecRequiresCookieAndCsrfAndDocumentsResponses() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(CREATE + ".tags[0]").value("Broadcast"))
                // 쿠키와 CSRF가 모두 필요하다: 요구사항 객체 하나(BroadcastOpenApiConfig)
                .andExpect(jsonPath(CREATE + ".security.length()").value(1))
                .andExpect(jsonPath(CREATE + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(CREATE + ".security[0].csrfHeader").exists())
                .andExpect(jsonPath(CREATE + ".responses['201'].headers.Location").exists())
                .andExpect(jsonPath(CREATE + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(CREATE + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(CREATE + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(CREATE + ".responses['403'].description",
                        org.hamcrest.Matchers.containsString("AUTH_ACCESS_DENIED"))) // BC-D068
                .andExpect(jsonPath(CREATE + ".responses['409']" + PROBLEM).value(PROBLEM_REF)) // BC-D069
                .andExpect(jsonPath(CREATE + ".responses['409'].description",
                        org.hamcrest.Matchers.containsString("BROADCAST_CHANGE_CONFLICT")))
                .andExpect(jsonPath(CREATE + ".responses['409'].description", // BC-D077 (1)
                        org.hamcrest.Matchers.containsString("MEMBER_EXPECTED_MEMBER_MISMATCH")))
                .andExpect(jsonPath(CREATE + ".responses['500']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath("$.components.schemas.BroadcastCreateRequest.properties.expectedMemberId.type")
                        .value("integer"))
                .andExpect(jsonPath("$.components.schemas.BroadcastCreateRequest.required",
                        org.hamcrest.Matchers.hasItem("expectedMemberId")))
                .andExpect(jsonPath("$.components.schemas.BroadcastCreateRequest.properties.title").exists())
                .andExpect(jsonPath("$.components.schemas.BroadcastCreateRequest.properties.description").exists())
                .andExpect(jsonPath("$.components.schemas.BroadcastCreateRequest.properties.ownerId").doesNotExist());
    }

    @Test
    void detailSpecIsPublicAndDocumentsResponses() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(DETAIL + ".tags[0]").value("Broadcast"))
                .andExpect(jsonPath(DETAIL + ".security").doesNotExist())
                .andExpect(jsonPath(DETAIL + ".responses['200']").exists())
                .andExpect(jsonPath(DETAIL + ".responses['404']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(DETAIL + ".responses['500']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath("$.components.schemas.BroadcastResponse.properties.ownerNickname").exists())
                .andExpect(jsonPath("$.components.schemas.BroadcastResponse.properties.reconnectDeadlineAt").exists())
                .andExpect(jsonPath("$.components.schemas.BroadcastResponse.properties.streamPathId").doesNotExist());
    }

    @Test
    void myBroadcastsSpecRequiresCookieAndDocumentsPaging() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(MINE + ".tags[0]").value("Broadcast"))
                .andExpect(jsonPath(MINE + ".security.length()").value(1))
                .andExpect(jsonPath(MINE + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(MINE + ".security[0].csrfHeader").doesNotExist())
                .andExpect(jsonPath(MINE + ".parameters[?(@.name == 'page')]").exists())
                .andExpect(jsonPath(MINE + ".parameters[?(@.name == 'size')]").exists())
                .andExpect(jsonPath(MINE + ".responses['200']").exists())
                .andExpect(jsonPath(MINE + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(MINE + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath("$.components.schemas.MyBroadcastResponse.properties.ownerNickname").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.MyBroadcastPageResponse.properties.totalPages").exists());
    }

    @Test
    void publicListSpecIsPublicAndDocumentsSearchAndPaging() throws Exception { // BC-T032(BC-W04)
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(LIST + ".tags[0]").value("Broadcast"))
                .andExpect(jsonPath(LIST + ".security").doesNotExist())
                .andExpect(jsonPath(LIST + ".parameters[?(@.name == 'keyword')]").exists())
                .andExpect(jsonPath(LIST + ".parameters[?(@.name == 'page')]").exists())
                .andExpect(jsonPath(LIST + ".parameters[?(@.name == 'size')]").exists())
                .andExpect(jsonPath(LIST + ".responses['200']").exists())
                .andExpect(jsonPath(LIST + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(LIST + ".responses['500']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(LIST + ".responses['401']").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.PublicBroadcastResponse.properties.ownerNickname").exists())
                .andExpect(jsonPath("$.components.schemas.PublicBroadcastResponse.properties.description").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.PublicBroadcastResponse.properties.streamPathId").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.PublicBroadcastPageResponse.properties.totalPages").exists());
    }

    /**
     * BC-T032(BC-W11, BC-D072 (6)): Endpoint마다 Spec이 선언한 응답 코드 집합이 실제 응답 계약과 정확히 같다(빠짐·남는 코드 없음).
     * 각 코드를 실제로 내는 경로는 REST 통합 테스트가 확인한다(대조는 test-spec 2장). 성공 응답 본문 형식과 오류 응답의
     * ProblemDetail 형식도 Endpoint별로 본다.
     */
    @Test
    void eachEndpointDocumentsExactlyItsActualResponses() throws Exception {
        String docs = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        Map<String, Set<String>> contract = Map.of(
                CREATE, Set.of("201", "400", "401", "403", "409", "500"),
                UPDATE, Set.of("204", "400", "401", "403", "404", "409"),
                DELETE, Set.of("204", "401", "403", "404", "409"),
                DETAIL, Set.of("200", "404", "500"),
                MINE, Set.of("200", "400", "401"),
                LIST, Set.of("200", "400", "500"));

        contract.forEach((operation, codes) -> {
            Map<String, Object> responses = JsonPath.read(docs, operation + ".responses");
            assertThat(responses.keySet()).as(operation).containsExactlyInAnyOrderElementsOf(codes);
            codes.stream().filter(code -> code.charAt(0) != '2').forEach(code -> assertThat(
                    (String) JsonPath.read(docs, operation + ".responses['" + code + "']" + PROBLEM))
                    .as(operation + " " + code).isEqualTo(PROBLEM_REF));
        });
        assertThat(successSchema(docs, CREATE, "201")).isEqualTo("#/components/schemas/BroadcastResponse"); // 본문 있음
        // 생성 응답의 실제 형식(JSON)을 Spec에 명시한다(추론값 */* 아님, BC-W11 S6 별도 보고 Q2=b)
        assertThat(JsonPath.<Map<String, Object>>read(docs, CREATE + ".responses['201'].content").keySet())
                .containsExactly("application/json");
        assertThat(JsonPath.<Map<String, Object>>read(docs, UPDATE + ".responses['204']")).doesNotContainKey("content");
        assertThat(JsonPath.<Map<String, Object>>read(docs, DELETE + ".responses['204']")).doesNotContainKey("content");
        assertThat(successSchema(docs, DETAIL, "200")).isEqualTo("#/components/schemas/BroadcastResponse");
        assertThat(successSchema(docs, MINE, "200")).isEqualTo("#/components/schemas/MyBroadcastPageResponse");
        assertThat(successSchema(docs, LIST, "200")).isEqualTo("#/components/schemas/PublicBroadcastPageResponse");
    }

    /** 성공 응답 본문 스키마. 미디어 유형 표기는 springdoc 추론값이라 보지 않는다(관찰 기록은 regression-log). */
    private static String successSchema(String docs, String operation, String code) {
        List<String> refs = JsonPath.read(docs, operation + ".responses['" + code + "'].content.*.schema['$ref']");
        assertThat(refs).as(operation + " " + code).hasSize(1);
        return refs.get(0);
    }

    @Test
    void statusEnumMatchesDomain() throws Exception { // BC-T031
        String docs = mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        List<String> expected = Arrays.stream(BroadcastStatus.values()).map(Enum::name).toList();

        List<String> detail = JsonPath.read(docs, "$.components.schemas.BroadcastResponse.properties.status.enum");
        List<String> mine = JsonPath.read(docs, "$.components.schemas.MyBroadcastResponse.properties.status.enum");
        List<String> publicList = JsonPath.read(docs,
                "$.components.schemas.PublicBroadcastResponse.properties.status.enum");
        assertThat(detail).containsExactlyElementsOf(expected);
        assertThat(mine).containsExactlyElementsOf(expected);
        assertThat(publicList).containsExactlyElementsOf(expected);
    }

    /**
     * RF-D021 대표 사례: required(키가 항상 있음)와 nullable(값이 null일 수 있음)은 따로 본다. 상태에 따라 비는 시각과 설명은
     * required이면서 null 허용(OpenAPI 3.1 타입 배열), 항상 있는 값은 null 불가다. 실제 null 응답은 BroadcastApiIntegrationTest(BC-T004).
     */
    @Test
    void detailSchemaSeparatesRequiredFromNullable() throws Exception {
        String docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String base = "$.components.schemas.BroadcastResponse";

        List<String> required = JsonPath.read(docs, base + ".required");
        assertThat(required).contains("id", "title", "status", "startedAt", "description", "endedAt");
        for (String nullable : List.of("description", "startedAt", "interruptedAt", "reconnectDeadlineAt", "endedAt")) {
            assertThat((Object) JsonPath.read(docs, base + ".properties." + nullable + ".type")).as(nullable)
                    .isEqualTo(List.of("string", "null"));
        }
        assertThat((Object) JsonPath.read(docs, base + ".properties.title.type")).isEqualTo("string");
        assertThat((Object) JsonPath.read(docs, base + ".properties.id.type")).isEqualTo("integer");
    }
}
