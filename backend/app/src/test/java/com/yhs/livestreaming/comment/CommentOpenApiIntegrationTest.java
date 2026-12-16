package com.yhs.livestreaming.comment;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import org.hamcrest.Matcher;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;

/** CM-T029(CM-W03 몫): 작성 Spec이 실제 응답({@link CommentCreateApiIntegrationTest})과 같은 상태·코드·보안 요구사항을 문서화한다(G-D008). */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class CommentOpenApiIntegrationTest {

    private static final String CREATE = "$.paths['/api/v1/broadcasts/{broadcastId}/comments'].post";
    private static final String SCHEMAS = "$.components.schemas.";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void createSpecRequiresCookieAndCsrfAndDocumentsResponses() throws Exception {
        ResultActions docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(CREATE + ".tags[0]").value("Comment"))
                .andExpect(jsonPath(CREATE + ".security", Matchers.hasSize(1))) // 원소 하나 = "쿠키 그리고 CSRF"
                .andExpect(jsonPath(CREATE + ".security[0].keys()", Matchers.containsInAnyOrder(
                        OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME, OpenApiConfig.CSRF_HEADER_SCHEME)))
                .andExpect(jsonPath(CREATE + ".parameters[*].name", Matchers.contains("broadcastId")))
                .andExpect(jsonPath(CREATE + ".responses.keys()",
                        Matchers.containsInAnyOrder("201", "400", "401", "403", "404", "500", "503")))
                .andExpect(jsonPath(CREATE + ".responses['201'].headers").doesNotExist())
                .andExpect(jsonPath(CREATE + ".responses['201'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/CommentResponse"));
        expectProblem(docs, "400", Matchers.allOf(Matchers.containsString("COMMON_INVALID_INPUT"),
                Matchers.containsString("COMMON_BAD_REQUEST")));
        expectProblem(docs, "401", Matchers.containsString("AUTH_UNAUTHENTICATED"));
        expectProblem(docs, "403", Matchers.allOf(Matchers.containsString("AUTH_ACCESS_DENIED"),
                Matchers.containsString("AUTH_CSRF_INVALID")));
        expectProblem(docs, "404", Matchers.containsString("BROADCAST_NOT_FOUND"));
        expectProblem(docs, "500", Matchers.containsString("COMMON_INTERNAL_ERROR"));
        expectProblem(docs, "503", Matchers.containsString("AUTH_SESSION_STORE_UNAVAILABLE"));
    }

    private static void expectProblem(ResultActions docs, String status, Matcher<String> description) throws Exception {
        String response = CREATE + ".responses['" + status + "']";
        docs.andExpect(jsonPath(response + ".content['application/problem+json'].schema['$ref']")
                        .value("#/components/schemas/ProblemDetail"))
                .andExpect(jsonPath(response + ".description", description));
    }

    @Test
    void schemasMatchTheActualFields() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(SCHEMAS + "CommentCreateRequest.properties.keys()", Matchers.contains("content")))
                .andExpect(jsonPath(SCHEMAS + "CommentCreateRequest.required", Matchers.contains("content")))
                .andExpect(jsonPath(SCHEMAS + "CommentResponse.properties.keys()", Matchers.containsInAnyOrder("id",
                        "broadcastId", "authorId", "authorNickname", "content", "createdAt", "updatedAt")));
    }
}
