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

/**
 * CM-T029(CM-W03~CM-W05 몫): 네 API의 Spec이 실제 응답({@link CommentCreateApiIntegrationTest},
 * {@link CommentListApiIntegrationTest}, {@link CommentChangeApiIntegrationTest})과 같은 상태·코드·보안 요구사항을 문서화한다(G-D008).
 */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class CommentOpenApiIntegrationTest {

    private static final String CREATE = "$.paths['/api/v1/broadcasts/{broadcastId}/comments'].post";
    private static final String LIST = "$.paths['/api/v1/broadcasts/{broadcastId}/comments'].get";
    private static final String EDIT = "$.paths['/api/v1/broadcasts/{broadcastId}/comments/{commentId}'].patch";
    private static final String DELETE = "$.paths['/api/v1/broadcasts/{broadcastId}/comments/{commentId}'].delete";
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
                        Matchers.containsInAnyOrder("201", "400", "401", "403", "404", "409", "500", "503")))
                .andExpect(jsonPath(CREATE + ".responses['201'].headers").doesNotExist())
                .andExpect(jsonPath(CREATE + ".responses['201'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/CommentResponse"));
        expectProblem(docs, CREATE, "400", Matchers.allOf(Matchers.containsString("COMMON_INVALID_INPUT"),
                Matchers.containsString("expectedMemberId"), Matchers.containsString("COMMON_BAD_REQUEST")));
        expectProblem(docs, CREATE, "409", Matchers.containsString("MEMBER_EXPECTED_MEMBER_MISMATCH"));
        expectProblem(docs, CREATE, "401", Matchers.containsString("AUTH_UNAUTHENTICATED"));
        expectProblem(docs, CREATE, "403", Matchers.allOf(Matchers.containsString("AUTH_ACCESS_DENIED"),
                Matchers.containsString("AUTH_CSRF_INVALID")));
        expectProblem(docs, CREATE, "404", Matchers.containsString("BROADCAST_NOT_FOUND"));
        expectProblem(docs, CREATE, "500", Matchers.containsString("COMMON_INTERNAL_ERROR"));
        expectProblem(docs, CREATE, "503", Matchers.containsString("AUTH_SESSION_STORE_UNAVAILABLE"));
    }

    private static void expectProblem(ResultActions docs, String operation, String status, Matcher<String> description)
            throws Exception {
        String response = operation + ".responses['" + status + "']";
        docs.andExpect(jsonPath(response + ".content['application/problem+json'].schema['$ref']")
                        .value("#/components/schemas/ProblemDetail"))
                .andExpect(jsonPath(response + ".description", description));
    }

    @Test
    void listSpecIsPublicAndDocumentsPagingAndResponses() throws Exception {
        ResultActions docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(LIST + ".tags[0]").value("Comment"))
                .andExpect(jsonPath(LIST + ".security").doesNotExist())
                .andExpect(jsonPath(LIST + ".parameters[*].name",
                        Matchers.containsInAnyOrder("broadcastId", "page", "size")))
                .andExpect(jsonPath(LIST + ".parameters[?(@.name == 'page')].required", Matchers.contains(false)))
                .andExpect(jsonPath(LIST + ".parameters[?(@.name == 'size')].required", Matchers.contains(false)))
                .andExpect(jsonPath(LIST + ".responses.keys()", Matchers.containsInAnyOrder("200", "400", "404", "500")))
                .andExpect(jsonPath(LIST + ".responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/CommentPageResponse"))
                .andExpect(jsonPath(SCHEMAS + "CommentPageResponse.properties.keys()", Matchers.containsInAnyOrder(
                        "items", "page", "size", "totalElements", "totalPages")))
                .andExpect(jsonPath(SCHEMAS + "CommentPageResponse.properties.items.items['$ref']")
                        .value("#/components/schemas/CommentResponse"));
        expectProblem(docs, LIST, "400", Matchers.allOf(Matchers.containsString("COMMON_INVALID_INPUT"),
                Matchers.containsString("COMMON_BAD_REQUEST")));
        expectProblem(docs, LIST, "404", Matchers.containsString("BROADCAST_NOT_FOUND"));
        expectProblem(docs, LIST, "500", Matchers.allOf(Matchers.containsString("COMMON_INTERNAL_ERROR"),
                Matchers.containsString("작성자")));
    }

    @Test
    void editSpecRequiresCookieAndCsrfAndDocumentsResponses() throws Exception {
        ResultActions docs = expectChangeSpec(EDIT, "200");
        docs.andExpect(jsonPath(EDIT + ".responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/CommentResponse"))
                .andExpect(jsonPath(EDIT + ".requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/CommentUpdateRequest"))
                .andExpect(jsonPath(SCHEMAS + "CommentUpdateRequest.properties.keys()", Matchers.contains("content")))
                .andExpect(jsonPath(SCHEMAS + "CommentUpdateRequest.required", Matchers.contains("content")));
        expectProblem(docs, EDIT, "400", Matchers.allOf(Matchers.containsString("COMMON_INVALID_INPUT"),
                Matchers.containsString("COMMON_BAD_REQUEST")));
    }

    @Test
    void deleteSpecRequiresCookieAndCsrfAndDocumentsResponses() throws Exception {
        ResultActions docs = expectChangeSpec(DELETE, "204");
        docs.andExpect(jsonPath(DELETE + ".responses['204'].content").doesNotExist())
                .andExpect(jsonPath(DELETE + ".requestBody").doesNotExist());
        expectProblem(docs, DELETE, "400", Matchers.containsString("COMMON_BAD_REQUEST"));
    }

    private ResultActions expectChangeSpec(String operation, String success) throws Exception {
        ResultActions docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".tags[0]").value("Comment"))
                .andExpect(jsonPath(operation + ".security", Matchers.hasSize(1))) // 원소 하나 = "쿠키 그리고 CSRF"
                .andExpect(jsonPath(operation + ".security[0].keys()", Matchers.containsInAnyOrder(
                        OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME, OpenApiConfig.CSRF_HEADER_SCHEME)))
                .andExpect(jsonPath(operation + ".parameters[*].name",
                        Matchers.containsInAnyOrder("broadcastId", "commentId")))
                .andExpect(jsonPath(operation + ".responses.keys()",
                        Matchers.containsInAnyOrder(success, "400", "401", "403", "404", "409", "500", "503")));
        expectProblem(docs, operation, "401", Matchers.containsString("AUTH_UNAUTHENTICATED"));
        expectProblem(docs, operation, "403", Matchers.allOf(Matchers.containsString("AUTH_ACCESS_DENIED"),
                Matchers.containsString("AUTH_CSRF_INVALID")));
        expectProblem(docs, operation, "404", Matchers.allOf(Matchers.containsString("BROADCAST_NOT_FOUND"),
                Matchers.containsString("COMMENT_NOT_FOUND")));
        expectProblem(docs, operation, "409", Matchers.containsString("COMMENT_CHANGE_CONFLICT"));
        expectProblem(docs, operation, "500", Matchers.containsString("COMMON_INTERNAL_ERROR"));
        expectProblem(docs, operation, "503", Matchers.containsString("AUTH_SESSION_STORE_UNAVAILABLE"));
        return docs;
    }

    @Test
    void schemasMatchTheActualFields() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(SCHEMAS + "CommentCreateRequest.properties.keys()",
                        Matchers.containsInAnyOrder("content", "expectedMemberId")))
                .andExpect(jsonPath(SCHEMAS + "CommentCreateRequest.required",
                        Matchers.containsInAnyOrder("content", "expectedMemberId")))
                .andExpect(jsonPath(SCHEMAS + "CommentCreateRequest.properties.expectedMemberId.type").value("integer"))
                .andExpect(jsonPath(SCHEMAS + "CommentCreateRequest.properties.expectedMemberId.format").value("int64"))
                .andExpect(jsonPath(SCHEMAS + "CommentResponse.properties.keys()", Matchers.containsInAnyOrder("id",
                        "broadcastId", "authorId", "authorNickname", "content", "createdAt", "updatedAt")));
    }
}
