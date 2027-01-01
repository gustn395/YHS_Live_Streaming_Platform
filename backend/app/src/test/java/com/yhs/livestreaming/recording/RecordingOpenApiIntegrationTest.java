package com.yhs.livestreaming.recording;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yhs.livestreaming.global.openapi.OpenApiConfig;
import com.yhs.livestreaming.recording.app.OwnerRecording;
import java.util.Arrays;
import org.hamcrest.Matcher;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;

/** 다시보기 API의 Spec이 {@link ReplayApiIntegrationTest}의 실제 응답과 같은 상태·코드·보안 요구사항을 적는다(G-D008, RC-T080). */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class RecordingOpenApiIntegrationTest {

    private static final String LIST = "$.paths['/api/v1/recordings'].get";
    private static final String BY_BROADCAST = "$.paths['/api/v1/broadcasts/{broadcastId}/recordings'].get";
    private static final String DETAIL = "$.paths['/api/v1/recordings/{recordingId}'].get";
    private static final String DELETE = "$.paths['/api/v1/recordings/{recordingId}'].delete";
    private static final String PLAYBACK = "$.paths['/api/v1/recordings/{recordingId}/playback'].get";
    private static final String STATUS = "$.paths['/api/v1/broadcasts/{broadcastId}/recording/status'].get";

    @Autowired
    private MockMvc mockMvc;

    private ResultActions docs() throws Exception {
        return mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    @Test
    void documentsTheStatusesAndSchemas() throws Exception {
        expect(LIST, "RecordingPageResponse", "200", "400", "500");
        expect(BY_BROADCAST, "RecordingPageResponse", "200", "400", "404", "500");
        expect(DETAIL, "RecordingDetailResponse", "200", "400", "404", "500");
        expect(PLAYBACK, "RecordingPlaybackResponse", "200", "400", "404", "500", "503");
        expect(STATUS, "RecordingStatusResponse", "200", "400", "401", "403", "404", "500", "503");
    }

    private void expect(String operation, String schema, String... statuses) throws Exception {
        docs().andExpect(jsonPath(operation + ".tags[0]").value("Recording"))
                .andExpect(jsonPath(operation + ".responses.keys()", Matchers.containsInAnyOrder(statuses)))
                .andExpect(jsonPath(operation + ".responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/" + schema));
    }

    @Test
    void onlyTheOwnerStatusNeedsTheCookie() throws Exception {
        ResultActions docs = docs();
        for (String open : new String[]{LIST, BY_BROADCAST, DETAIL, PLAYBACK}) {
            docs.andExpect(jsonPath(open + ".security").doesNotExist());
        }
        docs.andExpect(jsonPath(STATUS + ".security[*].keys()", Matchers.contains(Matchers.contains(
                OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME))));
    }

    /** 요구사항 하나에 둘 다 있어야 "쿠키 그리고 CSRF"다. */
    @Test
    void documentsTheDeletionWithBothRequirements() throws Exception {
        docs().andExpect(jsonPath(DELETE + ".responses.keys()", Matchers.containsInAnyOrder("204", "400", "401", "403",
                        "404", "409", "500", "503")))
                .andExpect(jsonPath(DELETE + ".responses['204'].content").doesNotExist())
                .andExpect(jsonPath(DELETE + ".responses['409'].description",
                        Matchers.containsString("RECORDING_DELETE_NOT_ALLOWED")))
                .andExpect(jsonPath(DELETE + ".security.length()").value(1))
                .andExpect(jsonPath(DELETE + ".security[0].keys()", Matchers.containsInAnyOrder(
                        OpenApiConfig.ACCESS_TOKEN_COOKIE_SCHEME, OpenApiConfig.CSRF_HEADER_SCHEME)));
    }

    /** 명세의 enum은 type과 따로 검사하므로, 값이 없을 수 있으면 enum에도 JSON null이 있어야 한다. */
    @Test
    void theReasonsMayBeNull() throws Exception {
        String properties = "$.components.schemas.RecordingStatusResponse.properties.";
        docs().andExpect(jsonPath(properties + "stopReason.type", Matchers.contains("string", "null")))
                .andExpect(jsonPath(properties + "stopReason.enum", Matchers.contains("DURATION_LIMIT", "SIZE_LIMIT",
                        "DISK_LOW", "DISK_UNKNOWN", "UNSUPPORTED_CODEC", "STORAGE_LIMIT", null)))
                .andExpect(jsonPath(properties + "holdReason.type", Matchers.contains("string", "null")))
                .andExpect(jsonPath(properties + "holdReason.enum", Matchers.contains("LOST", "UNDETERMINED",
                        "UNSUPPORTED_TRACKS", "BOUNDARY_UNKNOWN", null)))
                .andExpect(jsonPath(properties + "status.enum", Matchers.not(Matchers.hasItem((Object) null))));
    }

    /** 상태가 늘면 설명도 함께 늘려야 한다(RC-D083 (5)). */
    @Test
    void describesEveryOwnerStatus() throws Exception {
        docs().andExpect(jsonPath("$.components.schemas.RecordingStatusResponse.properties.status.description",
                Matchers.allOf(Arrays.stream(OwnerRecording.Status.values())
                        .<Matcher<? super String>>map(status -> Matchers.containsString(status.name() + "(")).toList())));
    }

    @Test
    void explainsTheErrorsAndTheLimitOfTheTotals() throws Exception {
        docs().andExpect(jsonPath(LIST + ".description", Matchers.allOf(Matchers.containsString("전체 수"),
                        Matchers.containsString("비어도"))))
                .andExpect(jsonPath(PLAYBACK + ".responses['404'].description", Matchers.allOf(
                        Matchers.containsString("RECORDING_NOT_FOUND"), Matchers.containsString("RECORDING_FILE_NOT_FOUND"))))
                .andExpect(jsonPath(PLAYBACK + ".responses['503'].description", Matchers.allOf(
                        Matchers.containsString("RECORDING_STORAGE_UNAVAILABLE"),
                        Matchers.containsString("RECORDING_PLAYBACK_BUSY"))))
                .andExpect(jsonPath(STATUS + ".responses['404'].description", Matchers.allOf(
                        Matchers.containsString("BROADCAST_NOT_FOUND"), Matchers.containsString("RECORDING_NOT_FOUND"))));
    }
}
