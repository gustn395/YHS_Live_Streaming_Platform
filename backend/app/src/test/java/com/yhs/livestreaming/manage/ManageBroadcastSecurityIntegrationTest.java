package com.yhs.livestreaming.manage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;
import static testsupport.TestAuthentications.member;

import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * BC-T047(보안·바인딩): 관리 화면 방송 등록 폼(BC-D038·BC-D039)을 실제 운영 보안 체인 아래 MockMvc로 확인한다. 폼 바인딩
 * ({@code @ModelAttribute})·REST와 같은 BC-D024 판정·ownerId 위조 무시·미인증·CSRF를 본다. 실제 JSP 출력은
 * {@link ManageBroadcastRenderingIntegrationTest}가 본다. 이 테스트의 CSRF는 헤더(이중 제출)로 보낸다. BC-T080: 숨은 예상 memberId의
 * 형식(400 공통 오류 화면) → 회원 일치(409) → 제목·설명 검증 순서(BC-D077 (2)).
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@RecordApplicationEvents
class ManageBroadcastSecurityIntegrationTest {

    private static final String BROADCASTS = "/manage/broadcasts";
    private static final String TITLE_150 = "😀".repeat(150);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private String csrf;

    @BeforeEach
    void issueCsrf() throws Exception {
        csrf = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private long insertMember(String username, String nickname) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname);
    }

    private int broadcastCount() {
        return jdbc.queryForObject("SELECT count(*) FROM broadcasts", Integer.class);
    }

    /** 등록 화면이 숨은 필드로 그린 예상 memberId를 함께 보내는 정상 제출(BC-D077 (2)). */
    private static MockHttpServletRequestBuilder form(long expectedMemberId, Map<String, String> fields) {
        Map<String, String> withMember = new java.util.LinkedHashMap<>(fields);
        withMember.put("expectedMemberId", String.valueOf(expectedMemberId));
        return form(withMember);
    }

    private static MockHttpServletRequestBuilder form(Map<String, String> fields) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        fields.forEach(params::add);
        return post(BROADCASTS).contentType(MediaType.APPLICATION_FORM_URLENCODED).params(params);
    }

    private long broadcastEventCount() {
        return events.stream().filter(event -> event.getClass().getName().startsWith("com.yhs.livestreaming.broadcast"))
                .count();
    }

    @Test
    void validFormIsBoundAndCreatedForAuthenticatedOwnerOnly() throws Exception { // BC-T047 ownerId 위조
        long owner = insertMember("owner01", "방송자");
        long victim = insertMember("victim01", "다른 회원");

        mockMvc.perform(form(owner, Map.of("title", "  개발 라이브 ", "description", "  설명\n둘째 줄\t ",
                        "ownerId", String.valueOf(victim), "status", "LIVE"))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", BROADCASTS + "?result=created"));

        Map<String, Object> row = jdbc.queryForMap("SELECT owner_id, title, description, status FROM broadcasts");
        assertThat(row.get("owner_id")).isEqualTo(owner);
        assertThat(row.get("title")).isEqualTo("개발 라이브");
        assertThat(row.get("description")).isEqualTo("설명\n둘째 줄");
        assertThat(row.get("status")).isEqualTo("READY");
    }

    @Test
    void codePointBoundaryAndBlankDescriptionAreAccepted() throws Exception { // BC-T047(BC-D024 경계 통과)
        long owner = insertMember("owner01", "방송자");

        mockMvc.perform(form(owner, Map.of("title", TITLE_150, "description", "   "))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isSeeOther());

        Map<String, Object> row = jdbc.queryForMap("SELECT title, description FROM broadcasts");
        assertThat(row.get("title")).isEqualTo(TITLE_150);
        assertThat(row.get("description")).isNull();
    }

    static Stream<Arguments> invalidForms() {
        return Stream.of(
                Arguments.of("제목 누락", Map.of("description", "설명"), "title"),
                Arguments.of("제목 공백만", Map.of("title", "   "), "title"),
                Arguments.of("제목 151 code point", Map.of("title", TITLE_150 + "가"), "title"),
                Arguments.of("제목 제어 문자", Map.of("title", "제목\u0007"), "title"),
                Arguments.of("제목 서식 문자", Map.of("title", "제​목"), "title"),
                Arguments.of("설명 501자", Map.of("title", "제목", "description", "가".repeat(501)), "description"),
                Arguments.of("설명 제어 문자", Map.of("title", "제목", "description", "설명\u0000"), "description"),
                Arguments.of("설명 서식 문자", Map.of("title", "제목", "description", "설‮명"), "description"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidForms")
    void invalidFormRerendersWith400WithoutSavingAndRestAgrees(String name, Map<String, String> fields, String field)
            throws Exception { // BC-T047(BC-D038 (2)(3))
        long owner = insertMember("owner01", "방송자");

        mockMvc.perform(form(owner, fields).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest())
                .andExpect(view().name("manage/broadcasts/new"))
                .andExpect(model().attributeHasFieldErrors("form", field));

        mockMvc.perform(post("/api/v1/broadcasts").contentType(MediaType.APPLICATION_JSON)
                        .content(json(fields, owner)).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest());

        assertThat(broadcastCount()).isZero();
        assertThat(broadcastEventCount()).isZero();
    }

    @Test
    void mismatchedExpectedMemberIsAConflictPageBeforeInputValidation() throws Exception { // BC-T080, BC-D077 (2)
        long owner = insertMember("owner01", "방송자");
        long other = insertMember("other01", "다른 회원");

        // 제목이 틀려도 회원 일치를 먼저 본다: 입력을 다시 그리지 않고 409 공통 오류 화면이다
        mockMvc.perform(form(other, Map.of("title", "   ")).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isConflict())
                .andExpect(view().name("error/manage-error"))
                .andExpect(model().attribute("errorStatus", 409))
                .andExpect(model().attribute("errorReason", "expected-member-mismatch"));
        mockMvc.perform(form(other, Map.of("title", "제목")).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isConflict())
                .andExpect(model().attribute("errorReason", "expected-member-mismatch"));

        assertThat(broadcastCount()).isZero();
        assertThat(broadcastEventCount()).isZero();
    }

    @ParameterizedTest(name = "숨은 필드 [{0}]")
    @ValueSource(strings = {"", " ", "abc", "1.0", "0", "-1", "9223372036854775808"})
    void malformedExpectedMemberIsABadRequestPageWithoutEchoingInput(String hidden) throws Exception { // BC-T080
        long owner = insertMember("owner01", "방송자");

        mockMvc.perform(form(Map.of("title", "   ", "expectedMemberId", hidden))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest())
                .andExpect(forwardedUrl("/WEB-INF/views/error/manage-error.jsp"));

        assertThat(broadcastCount()).isZero();
    }

    @Test
    void missingExpectedMemberIsABadRequestPageWithoutEchoingInput() throws Exception { // BC-T080
        long owner = insertMember("owner01", "방송자");

        mockMvc.perform(form(Map.of("title", "제목")).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest())
                .andExpect(forwardedUrl("/WEB-INF/views/error/manage-error.jsp"));

        assertThat(broadcastCount()).isZero();
    }

    @Test
    void anonymousGetIsRedirectedToLoginWithOriginalPath() throws Exception { // BC-T047·T048(G-D021)
        mockMvc.perform(get(BROADCASTS))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login?from=%2Fmanage%2Fbroadcasts"));
        mockMvc.perform(get(BROADCASTS + "/new"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login?from=%2Fmanage%2Fbroadcasts%2Fnew"));
    }

    @Test
    void anonymousPostWithValidCsrfIsSentToLoginWithoutSaving() throws Exception { // BC-T047(G-D021 (1))
        mockMvc.perform(form(1L, Map.of("title", "제목")).with(RealCsrf.token(csrf)))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", "/login?from=%2Fmanage"));

        assertThat(broadcastCount()).isZero();
    }

    @Test
    void missingOrWrongCsrfIsForbiddenWithoutSaving() throws Exception { // BC-T047(BC-T044 이월)
        long owner = insertMember("owner01", "방송자");

        mockMvc.perform(form(owner, Map.of("title", "제목")).with(member(owner)))
                .andExpect(status().isForbidden());
        mockMvc.perform(form(owner, Map.of("title", "제목")).with(member(owner))
                        .cookie(new jakarta.servlet.http.Cookie(RealCsrf.COOKIE, csrf))
                        .header(RealCsrf.HEADER, "wrong-" + csrf))
                .andExpect(status().isForbidden());

        assertThat(broadcastCount()).isZero();
    }

    private static String json(Map<String, String> fields, long expectedMemberId) {
        StringBuilder out = new StringBuilder("{\"expectedMemberId\":" + expectedMemberId);
        fields.forEach((key, value) -> {
            if (out.length() > 1) {
                out.append(',');
            }
            out.append('"').append(key).append("\":\"").append(escape(value)).append('"');
        });
        return out.append('}').toString();
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder();
        value.codePoints().forEach(cp -> {
            if (cp < 0x20 || cp == '"' || cp == '\\') {
                out.append(String.format("\\u%04x", cp));
            } else {
                out.appendCodePoint(cp);
            }
        });
        return out.toString();
    }
}
