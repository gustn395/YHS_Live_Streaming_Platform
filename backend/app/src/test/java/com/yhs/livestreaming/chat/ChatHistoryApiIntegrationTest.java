package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.convert.ConversionService;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * 채팅 기록 조회 REST(CH-D011~CH-D014). 비로그인 조회·응답 형식(CH-T002), 논리 삭제·만료 제외(CH-T003), 방송 격리(CH-T004), 방송
 * 상태별 응답(CH-T005), 오류 응답(CH-T035 조회 몫), 닉네임 조회 실패(CH-T047), 공개 경로 범위. 실제 보안 필터·PostgreSQL로 검증한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ChatHistoryApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @Qualifier("mvcConversionService")
    private ConversionService conversion;

    private int pathSeq;

    private String csrf;

    @BeforeEach
    void issueCsrf() throws Exception {
        csrf = RealCsrf.issue(mockMvc);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM chat_messages");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    private long insertMember(String username, String nickname) {
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", Long.class, username, username + "@example.com", nickname);
    }

    /** 상태별 필수 열을 채운 방송 Fixture(BC-D022). */
    private long insertBroadcast(long ownerId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, active_stream_session_id,
                    started_at, interrupted_at, reconnect_deadline_at, ended_at, version, created_at, updated_at)
                SELECT ?, '방송', '설명', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '181 seconds' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END,
                       0, now(), now()
                FROM (SELECT ?::varchar AS s, now() - interval '1 hour' AS t) x
                RETURNING id
                """, Long.class, ownerId, String.format("%032d", ++pathSeq), status);
    }

    /** created_at은 지금으로부터 {@code ageSeconds}초 전. ID는 DB가 발급한다(CH-D008). */
    private long insertMessage(long broadcastId, long senderId, String content, long ageSeconds) {
        return jdbc.queryForObject("""
                INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at)
                VALUES (?, ?, ?, 'TEXT', ?, now() - ? * interval '1 second') RETURNING id
                """, Long.class, broadcastId, senderId, UUID.randomUUID(), content, ageSeconds);
    }

    private long insertDonation(long broadcastId, long donorId, long donationId, long ageSeconds) {
        return jdbc.queryForObject("INSERT INTO chat_messages (broadcast_id, sender_id, message_type, donation_id, "
                + "donation_amount, created_at) VALUES (?, ?, 'DONATION', ?, 5000, now() - make_interval(secs => ?)) "
                + "RETURNING id", Long.class, broadcastId, donorId, donationId, ageSeconds);
    }

    private ResultActions getChats(long broadcastId, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcastId + "/chats" + query));
    }

    private String okBody(long broadcastId, String query) throws Exception {
        return getChats(broadcastId, query).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static List<Long> ids(String body) {
        return ChatSendFixtures.messageIds(body);
    }

    @Test
    void anonymousReadsNewestFirstWithMessageFields() throws Exception { // CH-T002
        long owner = insertMember("owner01", "방송자");
        long viewer = insertMember("viewer01", "시청자");
        long broadcast = insertBroadcast(owner, "LIVE");
        long first = insertMessage(broadcast, viewer, "처음", 20);
        long second = insertMessage(broadcast, owner, "두번째", 10);

        String body = okBody(broadcast, "");

        assertThat(ids(body)).containsExactly(second, first);
        Map<String, Object> page = JsonPath.read(body, "$");
        assertThat(page).containsOnlyKeys("items", "nextCursor", "hasNext");
        assertThat(JsonPath.<Boolean>read(body, "$.hasNext")).isFalse();
        assertThat(JsonPath.<Object>read(body, "$.nextCursor")).isNull();
        Map<String, Object> item = JsonPath.read(body, "$.items[1]");
        assertThat(item).containsOnlyKeys("messageId", "broadcastId", "senderId", "senderNickname", "messageType",
                "content", "donationAmount", "createdAt");
        assertThat(item).containsEntry("senderNickname", "시청자").containsEntry("messageType", "TEXT")
                .containsEntry("content", "처음").containsEntry("donationAmount", null);
        assertThat(((Number) item.get("broadcastId")).longValue()).isEqualTo(broadcast);
        assertThat(((Number) item.get("senderId")).longValue()).isEqualTo(viewer);
    }

    @Test
    void cursorWalksOlderPagesAndDefaultSizeIsThirty() throws Exception { // CH-T002
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "ENDED");
        for (int i = 0; i < 31; i++) {
            insertMessage(broadcast, owner, "m" + i, 100 - i);
        }

        String first = okBody(broadcast, "");
        assertThat(ids(first)).hasSize(30);
        assertThat(JsonPath.<Boolean>read(first, "$.hasNext")).isTrue();
        long cursor = JsonPath.<Number>read(first, "$.nextCursor").longValue();
        assertThat(cursor).isEqualTo(ids(first).get(29));

        String second = okBody(broadcast, "?before=" + cursor + "&size=30");
        assertThat(ids(second)).hasSize(1).allMatch(id -> id < cursor);
        assertThat(JsonPath.<Boolean>read(second, "$.hasNext")).isFalse();
        assertThat(JsonPath.<Object>read(second, "$.nextCursor")).isNull();
    }

    @Test
    void deletedAndExpiredMessagesAreExcluded() throws Exception { // CH-T003
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "INTERRUPTED");
        long kept = insertMessage(broadcast, owner, "남음", 60);
        long deleted = insertMessage(broadcast, owner, "삭제됨", 50);
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id = ?", deleted);
        insertMessage(broadcast, owner, "만료", 31L * 24 * 3600);

        String body = okBody(broadcast, "");

        assertThat(ids(body)).containsExactly(kept);
        assertThat(body).doesNotContain("삭제됨", "만료");
    }

    @Test
    void otherBroadcastMessagesDoNotMix() throws Exception { // CH-T004
        long owner = insertMember("owner01", "방송자");
        long mine = insertBroadcast(owner, "LIVE");
        long other = insertBroadcast(owner, "LIVE");
        long own = insertMessage(mine, owner, "내 방송", 10);
        insertMessage(other, owner, "다른 방송", 5);

        assertThat(ids(okBody(mine, ""))).containsExactly(own);
    }

    @Test
    void readyBroadcastReturnsEmptyPage() throws Exception { // CH-T005
        long owner = insertMember("owner01", "방송자");
        long ready = insertBroadcast(owner, "READY");

        String body = okBody(ready, "");

        assertThat(JsonPath.<List<?>>read(body, "$.items")).isEmpty();
        assertThat(JsonPath.<Boolean>read(body, "$.hasNext")).isFalse();
        assertThat(JsonPath.<Object>read(body, "$.nextCursor")).isNull();
    }

    @Test
    void missingAndDeletedBroadcastAreNotFound() throws Exception { // CH-T005
        long owner = insertMember("owner01", "방송자");
        long deleted = insertBroadcast(owner, "ENDED");
        insertMessage(deleted, owner, "남은 메시지", 10);
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", deleted);

        for (long id : new long[] {deleted, 987654321L}) {
            getChats(id, "").andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
        }
    }

    @Test
    void invalidParametersAreInvalidInput() throws Exception { // CH-T035(CH-D012 (2))
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");

        for (String query : List.of("?size=0", "?size=101", "?before=0", "?before=-1", "?before=abc", "?size=x",
                "?before=99999999999999999999", "?after=-1", "?after=abc", "?after=99999999999999999999",
                "?after=0&size=0", "?after=0&size=101", "?before=5&after=1", "?before=0&after=0")) {
            getChats(broadcast, query).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"?before=, before", "?size=, size", "?before=%20, before", "?size=%20, size",
            "?before=&size=10, before", "?before=5&size=, size", "?after=, after", "?after=%20, after",
            "?after=1&size=, size", "?before=5&after=, after"})
    void emptyValuesAreInvalidInputNotOmission(String query, String parameter) throws Exception { // 빈 값은 생략이 아니다(CodeRabbit 반영)
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        insertMessage(broadcast, owner, "m", 10);

        getChats(broadcast, query).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"))
                .andExpect(jsonPath("$.detail").value(containsString(parameter)));
    }

    @Test
    void omittedParametersKeepNewestPageAndDefaultSize() throws Exception { // CH-D012, CodeRabbit 반영 회귀
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        List<Long> newestFirst = new ArrayList<>();
        for (int i = 0; i < 31; i++) {
            newestFirst.add(0, insertMessage(broadcast, owner, "m" + i, 100 - i));
        }

        String body = okBody(broadcast, "");
        assertThat(ids(body)).containsExactlyElementsOf(newestFirst.subList(0, 30));
        assertThat(JsonPath.<Boolean>read(body, "$.hasNext")).isTrue();
        assertThat(ids(okBody(broadcast, "?size=5"))).containsExactlyElementsOf(newestFirst.subList(0, 5));
        assertThat(ids(okBody(broadcast, "?before=" + newestFirst.get(29))))
                .containsExactly(newestFirst.get(30));
    }

    @Test
    void nonIntegerValuesNameTheParameter() throws Exception { // CH-D012 (2), S6 반영: 형식 오류는 어느 값인지 알린다
        getChats(1L, "?before=abc").andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)) // RF-02 F04 형식 유지
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"))
                .andExpect(jsonPath("$.detail").value(containsString("before")));
        mockMvc.perform(get("/api/v1/broadcasts/99999999999999999999/chats"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"))
                .andExpect(jsonPath("$.detail").value(containsString("broadcastId")));
    }

    @Test
    void sameCursorGivesSameResultWhenDataIsUnchanged() throws Exception { // CH-T002
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        for (int i = 0; i < 5; i++) {
            insertMessage(broadcast, owner, "m" + i, 100 - i);
        }
        long cursor = JsonPath.<Number>read(okBody(broadcast, "?size=2"), "$.nextCursor").longValue();

        assertThat(okBody(broadcast, "?before=" + cursor + "&size=2"))
                .isEqualTo(okBody(broadcast, "?before=" + cursor + "&size=2"));
    }

    @Test
    void walkingWithNextCursorIgnoresNewMessagesWithoutGapOrDuplicate() throws Exception { // CH-T002
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        List<Long> older = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            older.add(0, insertMessage(broadcast, owner, "m" + i, 100 - i));
        }

        List<Long> walked = new ArrayList<>();
        String body = okBody(broadcast, "?size=2");
        long arrived = -1;
        while (true) {
            walked.addAll(ids(body));
            if (arrived < 0) {
                arrived = insertMessage(broadcast, owner, "새 메시지", 0);
            }
            if (!JsonPath.<Boolean>read(body, "$.hasNext")) {
                break;
            }
            body = okBody(broadcast, "?size=2&before=" + JsonPath.<Number>read(body, "$.nextCursor").longValue());
        }

        assertThat(walked).containsExactlyElementsOf(older).doesNotContain(arrived);
    }

    @Test
    void hasNextIsExactWhenDeletedAndExpiredRowsAreMixed() throws Exception { // CH-T002 size+1 경계
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        long a = insertMessage(broadcast, owner, "a", 100);
        insertMessage(broadcast, owner, "만료", 31L * 24 * 3600);
        long b = insertMessage(broadcast, owner, "b", 90);
        long deleted = insertMessage(broadcast, owner, "삭제", 80);
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id = ?", deleted);
        long c = insertMessage(broadcast, owner, "c", 70);

        // 보이는 것은 c·b·a 3건. 남은 건수 = size(3)이면 다음 페이지가 없다
        String exact = okBody(broadcast, "?size=3");
        assertThat(ids(exact)).containsExactly(c, b, a);
        assertThat(JsonPath.<Boolean>read(exact, "$.hasNext")).isFalse();
        assertThat(JsonPath.<Object>read(exact, "$.nextCursor")).isNull();

        // 남은 건수 = size+1(3 = 2+1)이면 다음 페이지가 있고 커서는 마지막 반환 항목이다
        String more = okBody(broadcast, "?size=2");
        assertThat(ids(more)).containsExactly(c, b);
        assertThat(JsonPath.<Boolean>read(more, "$.hasNext")).isTrue();
        assertThat(JsonPath.<Number>read(more, "$.nextCursor").longValue()).isEqualTo(b);
    }

    // ---- 이후 방향 조회(CH-D040, CH-T025)

    @Test
    void afterWalkSeesNewCommitsAndSkipsDeletedWithoutGapOrDuplicate() throws Exception {
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        long other = insertBroadcast(owner, "LIVE");
        List<Long> saved = new ArrayList<>();
        for (int i = 0; i < 5; i++) { // 방송끼리 ID를 함께 발급하므로 이 방송의 ID는 건너뛴다
            saved.add(insertMessage(broadcast, owner, "m" + i, 100 - i));
            insertMessage(other, owner, "다른 방송", 100 - i);
        }

        String first = okBody(broadcast, "?size=2&after=" + (saved.get(0) - 1));
        assertThat(ids(first)).containsExactly(saved.get(0), saved.get(1));
        assertThat(JsonPath.<Number>read(first, "$.nextCursor").longValue()).isEqualTo(saved.get(1));

        // 페이지 사이: 아직 안 읽은 메시지와 이미 읽은 메시지를 지우고 새 메시지를 저장한다
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id IN (?, ?)", saved.get(0), saved.get(2));
        long arrived = insertMessage(broadcast, owner, "새 메시지", 0);

        String second = okBody(broadcast, "?size=2&after=" + saved.get(1));
        assertThat(ids(second)).containsExactly(saved.get(3), saved.get(4));
        assertThat(JsonPath.<Boolean>read(second, "$.hasNext")).isTrue();
        String last = okBody(broadcast, "?size=2&after=" + saved.get(4));
        assertThat(ids(last)).containsExactly(arrived);
        assertThat(JsonPath.<Boolean>read(last, "$.hasNext")).isFalse();
        assertThat(JsonPath.<Object>read(last, "$.nextCursor")).isNull();
    }

    @Test
    void mixedDonationsKeepCursorOrderAndNicknamesInBothDirections() throws Exception { // CH-T055 (4)
        long owner = insertMember("owner01", "방송자");
        long donor = insertMember("donor01", "후원자");
        long broadcast = insertBroadcast(owner, "LIVE");
        List<Long> saved = new ArrayList<>();
        for (int i = 0; i < 6; i++) { // TEXT, 후원, 후원, TEXT, 후원, 후원
            saved.add(i % 3 == 0 ? insertMessage(broadcast, owner, "m" + i, 100 - i)
                    : insertDonation(broadcast, donor, i, 100 - i));
        }

        List<Long> newestFirst = new ArrayList<>(saved);
        Collections.reverse(newestFirst);
        List<Long> older = new ArrayList<>();
        String page = okBody(broadcast, "?size=2");
        assertThat(JsonPath.<List<String>>read(page, "$.items[*].messageType")).containsOnly("DONATION");
        older.addAll(ids(page));
        while (JsonPath.<Boolean>read(page, "$.hasNext")) {
            page = okBody(broadcast, "?size=2&before=" + JsonPath.<Number>read(page, "$.nextCursor"));
            older.addAll(ids(page));
        }
        assertThat(older).containsExactlyElementsOf(newestFirst);

        List<Long> newer = new ArrayList<>();
        page = okBody(broadcast, "?size=2&after=0");
        newer.addAll(ids(page));
        while (JsonPath.<Boolean>read(page, "$.hasNext")) {
            page = okBody(broadcast, "?size=2&after=" + JsonPath.<Number>read(page, "$.nextCursor"));
            newer.addAll(ids(page));
        }
        assertThat(newer).containsExactlyElementsOf(saved);

        assertThat(JsonPath.<List<String>>read(okBody(broadcast, ""), "$.items[*].senderNickname"))
                .containsExactly("후원자", "후원자", "방송자", "후원자", "후원자", "방송자");
        assertThat(JsonPath.<List<Number>>read(okBody(broadcast, ""), "$.items[*].senderId"))
                .containsExactly(null, null, (int) owner, null, null, (int) owner); // CH-D077
    }

    @Test
    void afterAtOrBeyondNewestIsEmptyPage() throws Exception {
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        long newest = insertMessage(broadcast, owner, "m", 10);

        for (long after : new long[] {newest, newest + 1000, Long.MAX_VALUE}) {
            getChats(broadcast, "?after=" + after).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty())
                    .andExpect(jsonPath("$.hasNext").value(false))
                    .andExpect(jsonPath("$.nextCursor").isEmpty());
        }
        assertThat(ids(okBody(broadcast, "?after=0"))).containsExactly(newest);
    }

    // ---- 시각 기준 조회(CH-D080·CH-D081, CH-T059·CH-T060)

    private long insertMessageAt(long broadcastId, long senderId, String createdAt) {
        return jdbc.queryForObject("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, "
                + "content, created_at) VALUES (?, ?, gen_random_uuid(), 'TEXT', 'm', ?::timestamptz) RETURNING id",
                Long.class, broadcastId, senderId, createdAt);
    }

    /** 보관기간 안에 두려고 실행한 날짜를 쓴다. 테스트마다 한 번만 읽어, 자정(UTC)을 넘겨도 저장과 조회의 날짜가 같다. */
    private final LocalDate today = LocalDate.now(ZoneOffset.UTC);

    private String today(String time) {
        return today + "T" + time + "Z";
    }

    private List<Long> walkFrom(long broadcastId, String from, int size) throws Exception {
        String page = okBody(broadcastId, "?size=" + size + "&from=" + from);
        List<Long> walked = new ArrayList<>(ids(page));
        while (JsonPath.<Boolean>read(page, "$.hasNext")) {
            page = okBody(broadcastId, "?size=" + size + "&after=" + JsonPath.<Number>read(page, "$.nextCursor"));
            walked.addAll(ids(page));
        }
        return walked;
    }

    @Test
    void fromWalksSameTimestampsBeyondThePageSizeWithoutGapOrDuplicate() throws Exception {
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "ENDED");
        long other = insertBroadcast(owner, "ENDED");
        insertMessageAt(broadcast, owner, today("00:00:00.999999"));
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            expected.add(insertMessageAt(broadcast, owner, today("00:00:01")));
            insertMessageAt(other, owner, today("00:00:01"));
        }
        expected.add(insertMessageAt(broadcast, owner, today("00:00:02")));

        assertThat(walkFrom(broadcast, today("00:00:01"), 3)).containsExactlyElementsOf(expected);
    }

    /** 소수 초는 마이크로초로 버린 뒤 비교한다: 직전은 빠지고 동일·직후는 나온다. */
    @ParameterizedTest
    @ValueSource(strings = {"00:00:01.000005", "00:00:01.0000050", "00:00:01.000005001", "00:00:01.000005999"})
    void fromComparesAfterDroppingDigitsBelowMicroseconds(String time) throws Exception {
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "ENDED");
        insertMessageAt(broadcast, owner, today("00:00:01.000004"));
        long same = insertMessageAt(broadcast, owner, today("00:00:01.000005"));
        long next = insertMessageAt(broadcast, owner, today("00:00:01.000006"));

        assertThat(ids(okBody(broadcast, "?from=" + today(time)))).containsExactly(same, next);
    }

    /** 시각이 역전되면 이른 메시지가 섞일 수 있지만 from 이후 메시지는 빠지지 않는다(CH-D080 (4)). */
    @Test
    void fromKeepsEveryLaterMessageWhenTheClockWentBack() throws Exception {
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "ENDED");
        insertMessageAt(broadcast, owner, today("00:00:01"));
        long ahead = insertMessageAt(broadcast, owner, today("00:00:20"));
        long earlier = insertMessageAt(broadcast, owner, today("00:00:05"));
        long later = insertMessageAt(broadcast, owner, today("00:00:11"));

        assertThat(walkFrom(broadcast, today("00:00:10"), 2)).containsExactly(ahead, earlier, later);
    }

    @Test
    void fromExcludesDeletedAndExpiredAndHidesDonorId() throws Exception {
        long owner = insertMember("owner01", "방송자");
        long donor = insertMember("donor01", "후원자");
        long broadcast = insertBroadcast(owner, "INTERRUPTED");
        insertMessage(broadcast, owner, "만료", 31L * 24 * 3600);
        long deleted = insertMessage(broadcast, owner, "삭제됨", 50);
        jdbc.update("UPDATE chat_messages SET deleted_at = now() WHERE id = ?", deleted);
        long donation = insertDonation(broadcast, donor, 1, 40);
        long text = insertMessage(broadcast, owner, "남음", 30);

        String body = okBody(broadcast, "?from=0000-01-01T00:00:00Z");

        assertThat(ids(body)).containsExactly(donation, text);
        assertThat(JsonPath.<List<Number>>read(body, "$.items[*].senderId")).containsExactly(null, (int) owner);
        assertThat(JsonPath.<List<String>>read(body, "$.items[*].senderNickname")).containsExactly("후원자", "방송자");
    }

    @Test
    void fromFollowsEmptyAndBroadcastStateRules() throws Exception {
        long owner = insertMember("owner01", "방송자");
        long ended = insertBroadcast(owner, "ENDED");
        long ready = insertBroadcast(owner, "READY");
        insertMessage(ended, owner, "m", 10);
        insertDonation(ready, owner, 1, 10);

        for (String url : List.of(ended + "/chats?from=9999-12-31T23:59:59.999999999Z",
                ready + "/chats?from=0000-01-01T00:00:00Z")) {
            mockMvc.perform(get("/api/v1/broadcasts/" + url)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items").isEmpty())
                    .andExpect(jsonPath("$.hasNext").value(false))
                    .andExpect(jsonPath("$.nextCursor").isEmpty());
        }
        getChats(987654321L, "?from=0000-01-01T00:00:00Z").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BROADCAST_NOT_FOUND"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"?from=", "?from=%20", "?from=abc", "?from=1798359000000", "?from=2026-12-27T08:10:00",
            "?from=2026-12-27T08:10:00%2B09:00", "?from=2026-12-27T08:10:00+09:00", "?from=2026-02-30T00:00:00Z",
            "?from=2026-12-27T24:00:00Z", "?from=2026-12-27T23:59:60Z", "?from=2026-12-27T08:10:00.1234567890Z",
            "?from=%2B10000-01-01T00:00:00Z", "?from=2026-12-27T08:10:00Z&from=2026-12-27T08:10:00Z",
            "?from=2026-12-27T08:10:00Z&before=5", "?from=2026-12-27T08:10:00Z&after=0",
            "?from=2026-12-27T08:10:00Z&before=5&after=0"})
    void invalidFromIsInvalidInputBeforeBroadcastLookup(String query) throws Exception {
        // 없는 방송이어도 400이면 입력을 먼저 본 것이다
        mockMvc.perform(get(URI.create("/api/v1/broadcasts/987654321/chats" + query))).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"))
                .andExpect(jsonPath("$.detail").value(containsString("from")));
    }

    /** 전용 변환은 채팅 요청에만 있다. 애플리케이션의 공용 변환은 Spring 기본 동작 그대로다(CH-D081 (4)). */
    @Test
    void sharedInstantConversionIsUnchanged() {
        assertThat(conversion.convert("1798359000000", Instant.class)).isEqualTo(Instant.ofEpochMilli(1798359000000L));
        assertThat(conversion.convert("2026-12-27T24:00:00Z", Instant.class)).isEqualTo(Instant.parse("2026-12-28T00:00:00Z"));
    }

    @Test
    void invalidParametersWinOverMissingBroadcast() throws Exception { // ④ 설계 세부 Q2
        getChats(987654321L, "?size=0").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_INPUT"));
    }

    @Test
    void missingSenderIsInternalErrorWithLog(CapturedOutput output) throws Exception { // CH-T047(CH-D014)
        long owner = insertMember("owner01", "방송자");
        long broadcast = insertBroadcast(owner, "LIVE");
        insertMessage(broadcast, 987654L, "주인 없음", 10);

        getChats(broadcast, "").andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("COMMON_INTERNAL_ERROR"));

        assertThat(output.getAll())
                .containsPattern(Pattern.compile("\\bERROR\\b[^\\n]*GlobalExceptionHandler[^\\n]*처리하지 않은 예외"))
                .containsPattern(Pattern.compile("IllegalStateException: chat message sender not found: broadcastId="
                        + broadcast + ", senderId=987654"));
    }

    @Test
    void onlyGetOnNumericBroadcastIsPublic() throws Exception { // 공개 경로 범위(G-D004)
        mockMvc.perform(get("/api/v1/broadcasts/1/chats/1"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/broadcasts/1/chats").with(RealCsrf.token(csrf)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/broadcasts/abc/chats"))
                .andExpect(status().isUnauthorized());
    }
}
