package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T022~T024(DN-W07): 공개 후원 목록·합계 REST(DN-D048~DN-D053). 실제 보안 체인과 PostgreSQL을 쓰고 요청은 모두 비로그인이다. 장애는 대역이
 * 아니라 DB에서 일으킨다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PublicDonationApiIntegrationTest {

    private static final long MISSING_MEMBER = 987_654_321L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DonationFixtures fixtures;
    private long donor;
    private long broadcast;

    @BeforeEach
    void setUp() {
        fixtures = new DonationFixtures(jdbc);
        donor = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(999_999, "LIVE");
    }

    @AfterEach
    void cleanUp() {
        fixtures.cleanUp();
    }

    /** 기준 시각에서 second초 뒤에 확정된 5,000원 후원. */
    private long donate(long broadcastId, long donorId, String message, int second) {
        UUID orderId = fixtures.order(donorId, 999_999, broadcastId, UUID.randomUUID(), "COMPLETED");
        return jdbc.queryForObject("""
                INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, message, completed_at)
                SELECT id, broadcast_id, donor_id, recipient_id, amount, ?,
                    '2026-12-25T08:00:00.123456Z'::timestamptz + ? * interval '1 second'
                FROM donation_orders WHERE order_id = ? RETURNING id
                """, Long.class, message, second, orderId);
    }

    private ResultActions read(Object broadcastId, String suffix) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcastId + "/donations" + suffix));
    }

    private static String bodyOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static void assertProblem(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    /** 같은 JVM에서 닫히는 다른 컨텍스트의 라이브러리 오류가 섞일 수 있어 후원 조회 서비스의 로그만 센다. */
    private static List<String> errorLines(CapturedOutput output) {
        return output.getAll().lines()
                .filter(line -> line.contains(" ERROR ") && line.contains(".PublicDonationService ")).toList();
    }

    @Test
    void anonymousReadsOnlyThePublicFields() throws Exception {
        long id = donate(broadcast, donor, "<b>응원</b>", 0);

        String body = bodyOf(read(broadcast, "").andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)));

        assertThat(JsonPath.<Map<String, Object>>read(body, "$")).containsOnlyKeys("items", "nextCursor", "hasNext")
                .containsEntry("nextCursor", null).containsEntry("hasNext", false);
        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item).containsOnlyKeys("donationId", "donorNickname", "amount", "message", "completedAt")
                    .containsEntry("donorNickname", "회원1").containsEntry("amount", 5_000)
                    .containsEntry("message", "<b>응원</b>").containsEntry("completedAt", "2026-12-25T08:00:00.123456Z");
            assertThat(((Number) item.get("donationId")).longValue()).isEqualTo(id);
        });
    }

    @Test
    void aDonationWithoutAMessageKeepsTheKey() throws Exception {
        donate(broadcast, donor, null, 0);

        List<Map<String, Object>> items = JsonPath.read(bodyOf(read(broadcast, "")), "$.items");

        assertThat(items.get(0)).containsEntry("message", null);
    }

    @Test
    void followsNextCursorToTheEnd() throws Exception {
        List<Integer> expected = new ArrayList<>();
        for (int second = 0; second < 5; second++) {
            expected.add(0, (int) donate(broadcast, donor, null, second / 2)); // 둘씩 같은 시각
        }

        List<Integer> seen = new ArrayList<>();
        String query = "?size=2";
        int pages = 0;
        while (query != null) {
            String body = bodyOf(read(broadcast, query).andExpect(status().isOk()));
            seen.addAll(JsonPath.<List<Integer>>read(body, "$.items[*].donationId"));
            boolean hasNext = JsonPath.read(body, "$.hasNext");
            query = hasNext ? "?size=2&cursor=" + JsonPath.read(body, "$.nextCursor") : null;
            pages++;
        }

        assertThat(seen).containsExactlyElementsOf(expected);
        assertThat(pages).isEqualTo(3);
    }

    /** 다른 방송의 커서는 위치 값일 뿐이고 요청한 방송의 후원만 나온다(DN-D049 (5)). */
    @Test
    void aCursorFromAnotherBroadcastOnlyMovesThePosition() throws Exception {
        long other = fixtures.broadcast(999_999, "ENDED");
        donate(other, donor, "다른 방송", 1);
        donate(other, donor, "다른 방송", 5);
        String cursor = JsonPath.read(bodyOf(read(other, "?size=1")), "$.nextCursor");
        donate(broadcast, donor, "나중", 9);
        donate(broadcast, donor, "먼저", 2);

        String body = bodyOf(read(broadcast, "?cursor=" + cursor).andExpect(status().isOk()));

        assertThat(JsonPath.<List<String>>read(body, "$.items[*].message")).containsExactly("먼저");
    }

    @ParameterizedTest
    @ValueSource(strings = {"?cursor=", "?cursor=!!!!", "?cursor=djE6MToxMA==", "?cursor=1001", "?size=0", "?size=101",
            "?size=-1"})
    void invalidPagingIsRejected(String query) throws Exception {
        assertProblem(read(broadcast, query), 400, "COMMON_INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"?size=", "?size=%20", "?size=abc", "?size=2147483648"})
    void aSizeThatIsNotANumberIsRejected(String query) throws Exception {
        assertProblem(read(broadcast, query), 400, "COMMON_INVALID_INPUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/summary"})
    void aBroadcastIdBeyondTheLongRangeIsRejected(String suffix) throws Exception {
        assertProblem(read("99999999999999999999", suffix), 400, "COMMON_INVALID_INPUT");
    }

    @Test
    void aCursorLongerThanTheLimitIsRejected() throws Exception {
        assertProblem(read(broadcast, "?cursor=" + "A".repeat(5_000)), 400, "COMMON_INVALID_INPUT");
    }

    @Test
    void theSummaryCoversOnlyPublicDonations() throws Exception { // DN-T023
        donate(broadcast, donor, null, 0);
        donate(broadcast, donor, null, 1);
        long refunded = donate(broadcast, donor, null, 2);
        long partiallyCanceled = donate(broadcast, donor, null, 3);
        jdbc.update("UPDATE donation_orders SET status = 'REFUNDED' WHERE id = (SELECT order_id FROM donations WHERE id = ?)",
                refunded);
        jdbc.update("UPDATE donation_orders SET partial_canceled_at = now() WHERE id = "
                + "(SELECT order_id FROM donations WHERE id = ?)", partiallyCanceled);

        String summary = bodyOf(read(broadcast, "/summary").andExpect(status().isOk()));
        List<Integer> amounts = JsonPath.read(bodyOf(read(broadcast, "")), "$.items[*].amount");

        assertThat(JsonPath.<Map<String, Object>>read(summary, "$"))
                .containsExactlyInAnyOrderEntriesOf(Map.of("totalAmount", 10_000, "donationCount", 2));
        assertThat(amounts).containsExactly(5_000, 5_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "LIVE", "INTERRUPTED", "ENDED"})
    void aBroadcastWithoutDonationsIsEmptyNotMissing(String broadcastStatus) throws Exception {
        long target = fixtures.broadcast(999_999, broadcastStatus);

        read(target, "").andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.hasNext").value(false));
        read(target, "/summary").andExpect(status().isOk()).andExpect(jsonPath("$.totalAmount").value(0))
                .andExpect(jsonPath("$.donationCount").value(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/summary"})
    void missingAndDeletedBroadcastsAreTheSameNotFoundAndKeepTheData(String suffix) throws Exception { // DN-T024
        donate(broadcast, donor, "숨겨진 후원", 0);
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now(), deleted_at = now() WHERE id = ?", broadcast);

        assertProblem(read(Long.MAX_VALUE, suffix), 404, "BROADCAST_NOT_FOUND");
        ResultActions deleted = read(broadcast, suffix);

        assertProblem(deleted, 404, "BROADCAST_NOT_FOUND");
        assertThat(bodyOf(deleted)).doesNotContain("숨겨진 후원");
        assertThat(fixtures.count("donations")).isEqualTo(1);
    }

    @Test
    void withdrawnAndDisabledDonorsShowTheirStoredNickname() throws Exception {
        long withdrawn = fixtures.member("WITHDRAWN");
        long disabled = fixtures.member("DISABLED");
        jdbc.update("UPDATE members SET nickname = '탈퇴한 회원' WHERE id = ?", withdrawn);
        jdbc.update("UPDATE members SET nickname = '바꾼 이름' WHERE id = ?", disabled);
        donate(broadcast, withdrawn, null, 0);
        donate(broadcast, disabled, null, 1);

        List<String> nicknames = JsonPath.read(bodyOf(read(broadcast, "")), "$.items[*].donorNickname");

        assertThat(nicknames).containsExactly("바꾼 이름", "탈퇴한 회원");
    }

    @Test
    void aMissingDonorGetsTheFallbackNameAndOneErrorLine(CapturedOutput output) throws Exception {
        donate(broadcast, MISSING_MEMBER, "비밀 메시지", 0);
        donate(broadcast, MISSING_MEMBER, null, 1);
        donate(broadcast, donor, null, 2);

        String body = bodyOf(read(broadcast, "").andExpect(status().isOk()));

        assertThat(JsonPath.<List<String>>read(body, "$.items[*].donorNickname"))
                .containsExactly("회원1", "알 수 없는 회원", "알 수 없는 회원");
        assertThat(body).doesNotContain(String.valueOf(MISSING_MEMBER));
        assertThat(errorLines(output)).singleElement().asString()
                .contains("broadcastId=" + broadcast, "memberIds=[" + MISSING_MEMBER + "]").doesNotContain("비밀 메시지");
    }

    @Test
    void aMemberLookupFailureBreaksTheListButNotTheSummary(CapturedOutput output) throws Exception {
        donate(broadcast, donor, null, 0);
        jdbc.execute("ALTER TABLE members RENAME TO members_unavailable");
        try {
            ResultActions list = read(broadcast, "");

            assertProblem(list, 500, "COMMON_INTERNAL_ERROR");
            assertThat(bodyOf(list)).doesNotContain("members");
            read(broadcast, "/summary").andExpect(status().isOk()).andExpect(jsonPath("$.donationCount").value(1));
        } finally {
            jdbc.execute("ALTER TABLE members_unavailable RENAME TO members");
        }
        assertThat(output.getAll()).contains("relation \"members\" does not exist") // 500의 원인이 회원 조회 실패다
                .doesNotContain("memberIds=");
    }

    /** 두 GET만 공개다. CSRF를 갖춰도 다른 메서드와 하위 경로는 인증에서 막힌다. */
    @ParameterizedTest
    @CsvSource({"GET,'',200", "GET,/summary,200", "HEAD,'',401", "HEAD,/summary,401", "POST,'',401", "PUT,'',401",
            "PATCH,'',401", "DELETE,'',401", "POST,/summary,401", "PUT,/summary,401", "PATCH,/summary,401",
            "DELETE,/summary,401", "GET,/,401", "GET,/1,401", "GET,/summary/,401", "GET,/summary/1,401"})
    void onlyTheTwoGetsArePublic(String method, String suffix, int expected) throws Exception {
        String csrf = RealCsrf.issue(mockMvc);

        mockMvc.perform(request(HttpMethod.valueOf(method), "/api/v1/broadcasts/" + broadcast + "/donations" + suffix)
                        .with(RealCsrf.token(csrf)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/broadcasts/me/donations", "/api/v1/broadcasts/me/donations/summary",
            "/api/v1/donations/orders/00000000-0000-0000-0000-000000000000"})
    void neighboringPathsStayClosed(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }
}
