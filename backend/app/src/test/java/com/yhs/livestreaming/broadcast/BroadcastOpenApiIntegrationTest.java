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
                .andExpect(jsonPath(CREATE + ".responses['500']" + PROBLEM).value(PROBLEM_REF))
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
}
