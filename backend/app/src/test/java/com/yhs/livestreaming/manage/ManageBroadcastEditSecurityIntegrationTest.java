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

import com.yhs.livestreaming.broadcast.in.dto.BroadcastUpdateRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.PayloadApplicationEvent;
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
 * BC-T050·BC-T051(보안·바인딩·판정): 관리 화면 방송 수정·삭제(BC-D042~BC-D044)를 실제 운영 보안 체인 아래 MockMvc로 확인한다.
 * REST와 같은 app 서비스·판정 순서(삭제 제외 조회 → 소유권 → 상태), 인증 주체 기반 소유권, CSRF, 잘못된 id 404, 거부 때 변경·이벤트
 * 없음을 본다. 실제 JSP 출력은 {@link ManageBroadcastEditRenderingIntegrationTest}, 낙관적 잠금 경쟁은
 * {@code BroadcastMutationTransactionIntegrationTest}가 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@RecordApplicationEvents
class ManageBroadcastEditSecurityIntegrationTest {

    private static final String ERROR_VIEW = "/WEB-INF/views/error/manage-error.jsp";

    private static final String BROADCASTS = "/manage/broadcasts";
    private static final List<String> INVALID_IDS = List.of("abc", "1.5", "-1", "0", "9223372036854775808", "1e3");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private String csrf;
    private long owner;
    private long other;

    @BeforeEach
    void setUp() throws Exception {
        csrf = RealCsrf.issue(mockMvc);
        owner = insertMember("owner01", "방송자");
        other = insertMember("other01", "다른 회원");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    // ---- 수정 화면 GET (BC-D042 (1)) ----

    @Test
    void ownerGetsEditFormWithCurrentValuesAndStatus() throws Exception {
        long id = insertBroadcast(owner, "LIVE");

        Map<String, Object> model = mockMvc.perform(get(edit(id)).with(member(owner)))
                .andExpect(status().isOk())
                .andExpect(view().name("manage/broadcasts/edit"))
                .andReturn().getModelAndView().getModel();

        BroadcastUpdateRequest form = (BroadcastUpdateRequest) model.get("form");
        assertThat(form.title()).isEqualTo("기존 제목");
        assertThat(form.description()).isEqualTo("기존 설명");
    }

    @Test
    void editFormOfOthersOrMissingOrDeletedBroadcastIsRejected() throws Exception {
        long others = insertBroadcast(other, "READY");
        long deleted = insertBroadcast(owner, "ENDED");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);

        assertErrorPage(mockMvc.perform(get(edit(others)).with(member(owner))), 403);
        assertErrorPage(mockMvc.perform(get(edit(deleted)).with(member(owner))), 404);
        assertErrorPage(mockMvc.perform(get(edit(deleted + 1000)).with(member(owner))), 404);
    }

    @Test
    void anonymousEditFormIsRedirectedToLogin() throws Exception {
        long id = insertBroadcast(owner, "READY");

        mockMvc.perform(get(edit(id)))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/login?from=%2Fmanage%2Fbroadcasts%2F" + id + "%2Fedit"));
    }

    // ---- 수정 POST (BC-D042 (2)~(4)) ----

    @Test
    void ownerUpdateChangesOnlyTitleAndDescriptionAndRedirects() throws Exception {
        long id = insertBroadcast(owner, "INTERRUPTED");
        Map<String, Object> before = row(id);

        mockMvc.perform(form(edit(id), Map.of("title", "  새 제목 ", "description", " 새 설명 ",
                        "ownerId", String.valueOf(other), "status", "ENDED", "id", "999"))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", BROADCASTS + "?result=updated"));

        Map<String, Object> after = row(id);
        assertThat(after.get("title")).isEqualTo("새 제목");
        assertThat(after.get("description")).isEqualTo("새 설명");
        assertThat(after.get("version")).isEqualTo(1L);
        assertThat(withoutMutable(after)).isEqualTo(withoutMutable(before));
        assertThat(broadcastEventCount()).isZero();
    }

    @Test
    void sameValuesSucceedWithoutChangingVersionOrUpdatedAt() throws Exception {
        long id = insertBroadcast(owner, "READY");
        Map<String, Object> before = row(id);

        mockMvc.perform(form(edit(id), Map.of("title", " 기존 제목 ", "description", "기존 설명"))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", BROADCASTS + "?result=updated"));

        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void invalidInputRerendersWith400AfterOwnershipWithoutChanging() throws Exception {
        long id = insertBroadcast(owner, "READY");
        long others = insertBroadcast(other, "READY");
        Map<String, Object> before = row(id);

        mockMvc.perform(form(edit(id), Map.of("title", "   ", "description", "설명"))
                        .with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isBadRequest())
                .andExpect(view().name("manage/broadcasts/edit"))
                .andExpect(model().attributeHasFieldErrors("form", "title"));
        assertThat(row(id)).isEqualTo(before);

        // 다시 렌더링하기 전에 존재·소유권을 먼저 판정한다(REST PATCH는 이 경우 400, BC-D042 (3))
        assertErrorPage(mockMvc.perform(form(edit(others), Map.of("title", "   "))
                .with(member(owner)).with(RealCsrf.token(csrf))), 403);
        assertErrorPage(mockMvc.perform(form(edit(others + 1000), Map.of("title", "   "))
                .with(member(owner)).with(RealCsrf.token(csrf))), 404);
    }

    @Test
    void updateOfOthersOrDeletedBroadcastIsRejectedWithoutChanging() throws Exception {
        long others = insertBroadcast(other, "READY");
        long deleted = insertBroadcast(owner, "READY");
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);
        Map<String, Object> othersBefore = row(others);
        Map<String, Object> deletedBefore = row(deleted);

        assertErrorPage(mockMvc.perform(form(edit(others), Map.of("title", "탈취"))
                .with(member(owner)).with(RealCsrf.token(csrf))), 403);
        assertErrorPage(mockMvc.perform(form(edit(deleted), Map.of("title", "복구"))
                .with(member(owner)).with(RealCsrf.token(csrf))), 404);

        assertThat(row(others)).isEqualTo(othersBefore);
        assertThat(row(deleted)).isEqualTo(deletedBefore);
    }

    // ---- 삭제 POST (BC-D043) ----

    @ParameterizedTest
    @ValueSource(strings = {"READY", "ENDED"})
    void ownerDeletesReadyOrEndedAndPublishesOneEvent(String state) throws Exception {
        long id = insertBroadcast(owner, state);

        mockMvc.perform(post(delete(id)).with(member(owner)).with(RealCsrf.token(csrf)))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", BROADCASTS + "?result=deleted"));

        assertThat(row(id).get("deleted_at")).isNotNull();
        assertThat(broadcastEventCount()).isEqualTo(1);
        // 재삭제는 404이고 이벤트를 더하지 않는다
        assertErrorPage(mockMvc.perform(post(delete(id)).with(member(owner)).with(RealCsrf.token(csrf))), 404);
        assertThat(broadcastEventCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LIVE", "INTERRUPTED"})
    void directDeleteOfLiveOrInterruptedIsConflictWithoutChange(String state) throws Exception {
        long id = insertBroadcast(owner, state);
        Map<String, Object> before = row(id);

        assertErrorPage(mockMvc.perform(post(delete(id)).with(member(owner)).with(RealCsrf.token(csrf))), 409);

        assertThat(row(id)).isEqualTo(before);
        assertThat(broadcastEventCount()).isZero();
    }

    @Test
    void deleteOfOthersBroadcastIsForbiddenEvenWhenLive() throws Exception {
        for (String state : List.of("READY", "LIVE")) {
            long id = insertBroadcast(other, state);
            Map<String, Object> before = row(id);

            assertErrorPage(mockMvc.perform(post(delete(id)).with(member(owner)).with(RealCsrf.token(csrf))), 403);
            assertThat(row(id)).isEqualTo(before);
        }
        assertThat(broadcastEventCount()).isZero();
    }

    // ---- 공통: 미인증·CSRF·잘못된 id (BC-D042 (6), G-D021) ----

    @Test
    void anonymousPostsWithValidCsrfAreSentToLoginWithoutChange() throws Exception {
        long id = insertBroadcast(owner, "READY");
        Map<String, Object> before = row(id);

        for (MockHttpServletRequestBuilder request : List.of(form(edit(id), Map.of("title", "x")), post(delete(id)))) {
            mockMvc.perform(request.with(RealCsrf.token(csrf)))
                    .andExpect(status().isSeeOther())
                    .andExpect(header().string("Location", "/login?from=%2Fmanage"));
        }
        assertThat(row(id)).isEqualTo(before);
        assertThat(broadcastEventCount()).isZero();
    }

    @Test
    void missingOrWrongCsrfIsForbiddenWithoutChange() throws Exception {
        long id = insertBroadcast(owner, "READY");
        Map<String, Object> before = row(id);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequestBuilder request = i == 0 ? form(edit(id), Map.of("title", "x")) : post(delete(id));
            assertErrorPage(mockMvc.perform(request.with(member(owner))), 403);
        }
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequestBuilder request = i == 0 ? form(edit(id), Map.of("title", "x")) : post(delete(id));
            // 쿠키는 발급값, 헤더는 다른 값(이중 제출 불일치)
            assertErrorPage(mockMvc.perform(request.with(member(owner))
                    .cookie(new jakarta.servlet.http.Cookie(RealCsrf.COOKIE, csrf))
                    .header(RealCsrf.HEADER, "wrong-" + csrf)), 403);
        }
        assertThat(row(id)).isEqualTo(before);
        assertThat(broadcastEventCount()).isZero();
    }

    @Test
    void invalidIdsAreNotFoundForEveryEndpointWithoutChange() throws Exception {
        long id = insertBroadcast(owner, "READY");
        Map<String, Object> before = row(id);

        for (String invalid : INVALID_IDS) {
            String base = BROADCASTS + "/" + invalid;
            assertErrorPage(mockMvc.perform(get(base + "/edit").with(member(owner))), 404);
            assertErrorPage(mockMvc.perform(form(base + "/edit", Map.of("title", "x"))
                    .with(member(owner)).with(RealCsrf.token(csrf))), 404);
            assertErrorPage(mockMvc.perform(post(base + "/delete")
                    .with(member(owner)).with(RealCsrf.token(csrf))), 404);
        }
        assertThat(row(id)).isEqualTo(before);
        assertThat(broadcastEventCount()).isZero();
    }

    private static void assertErrorPage(org.springframework.test.web.servlet.ResultActions result, int status)
            throws Exception {
        result.andExpect(status().is(status)).andExpect(forwardedUrl(ERROR_VIEW));
    }

    private static String edit(long id) {
        return BROADCASTS + "/" + id + "/edit";
    }

    private static String delete(long id) {
        return BROADCASTS + "/" + id + "/delete";
    }

    private static MockHttpServletRequestBuilder form(String path, Map<String, String> fields) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        fields.forEach(params::add);
        return post(path).contentType(MediaType.APPLICATION_FORM_URLENCODED).params(params);
    }

    /** 발행된 broadcast 업무 이벤트 수. 일반 객체 이벤트는 {@link PayloadApplicationEvent}로 감싸 기록되므로 풀어서 센다. */
    private long broadcastEventCount() {
        return events.stream()
                .map(event -> event instanceof PayloadApplicationEvent<?> payload ? payload.getPayload() : event)
                .filter(event -> event.getClass().getName().startsWith("com.yhs.livestreaming.broadcast"))
                .count();
    }

    private long insertMember(String username, String nickname) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname);
    }

    private long insertBroadcast(long ownerId, String state) {
        long id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                + "version, created_at, updated_at) VALUES (?, '기존 제목', '기존 설명', ?, 'READY', 0, "
                + "TIMESTAMPTZ '2026-12-01 00:00:00+00', TIMESTAMPTZ '2026-12-01 00:00:00+00') RETURNING id",
                Long.class, ownerId, UUID.randomUUID().toString().replace("-", ""));
        if (!state.equals("READY")) {
            jdbc.update("UPDATE broadcasts SET status = ?, active_stream_session_id = ?, "
                    + "started_at = TIMESTAMPTZ '2026-12-01 01:00:00+00', "
                    + "interrupted_at = CASE WHEN ? = 'INTERRUPTED' THEN TIMESTAMPTZ '2026-12-01 01:01:00+00' END, "
                    + "reconnect_deadline_at = CASE WHEN ? = 'INTERRUPTED' THEN TIMESTAMPTZ '2026-12-01 01:04:00+00' END, "
                    + "ended_at = CASE WHEN ? = 'ENDED' THEN TIMESTAMPTZ '2026-12-01 01:02:00+00' END WHERE id = ?",
                    state, UUID.randomUUID(), state, state, state, id);
        }
        return id;
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM broadcasts WHERE id = ?", id);
    }

    private static Map<String, Object> withoutMutable(Map<String, Object> row) {
        Map<String, Object> fields = new HashMap<>(row);
        for (String mutable : new String[] {"title", "description", "version", "updated_at"}) {
            fields.remove(mutable);
        }
        return fields;
    }
}
