package com.yhs.livestreaming.recording;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.recording.app.BroadcastEndBackfillService;
import com.yhs.livestreaming.recording.app.RecordingDeletionService;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;
import testsupport.TestAuthentications;

/**
 * 다시보기 공개 조회·재생·소유자 상태 REST(RC-T010·RC-T029~RC-T033·RC-T035·RC-T038·RC-T039·RC-T080·RC-T081·RC-T083). 실제 보안 체인과
 * PostgreSQL, Broadcast·Member 공개 계약을 쓴다. 삭제와 탈퇴는 이벤트 없이 DB에서만 바꾼다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ReplayApiIntegrationTest {

    private static final ReplayStorageStub STORAGE = new ReplayStorageStub();
    private static final String ACCESS_KEY = "stub-access-key-value";
    private static final String SECRET_KEY = "stub-secret-key-value";
    private static final Duration RETENTION = Duration.ofDays(30);
    private static final Instant NOW = ReplayFixtures.NOW;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("recording.storage.endpoint", STORAGE::endpoint);
        registry.add("recording.storage.bucket", () -> "replays");
        registry.add("recording.storage.access-key", () -> ACCESS_KEY);
        registry.add("recording.storage.secret-key", () -> SECRET_KEY);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private jakarta.persistence.EntityManagerFactory entityManagerFactory;
    @Autowired
    private BroadcastEndBackfillService backfill;
    @Autowired
    private RecordingDeletionService deletions;

    private ReplayFixtures data;
    private long owner;

    @BeforeEach
    void setUp() {
        data = new ReplayFixtures(jdbc);
        data.clean();
        owner = data.member("방송자", "ACTIVE");
        STORAGE.answer = ReplayStorageStub.PRESENT;
        STORAGE.checkedPaths.clear();
    }

    @AfterEach
    void cleanUp() {
        data.clean();
    }

    private long replay(long ownerId, String title, Instant endedAt) {
        return data.published(data.broadcast(ownerId, title, endedAt), ownerId, endedAt);
    }

    private long broadcastOf(long recordingId) {
        return jdbc.queryForObject("SELECT broadcast_id FROM recordings WHERE id = ?", Long.class, recordingId);
    }

    private ResultActions read(String path) throws Exception {
        return mockMvc.perform(get("/api/v1" + path));
    }

    private static String bodyOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** 요청 경로만 뺀 오류 응답. 나머지가 같으면 응답으로 구분할 수 없다. */
    private static Map<String, Object> withoutInstance(ResultActions result) throws Exception {
        Map<String, Object> body = JsonPath.read(bodyOf(result), "$");
        assertThat(body.remove("instance")).isNotNull();
        return body;
    }

    private static List<String> titles(ResultActions result) throws Exception {
        return JsonPath.read(bodyOf(result.andExpect(status().isOk())), "$.items[*].title");
    }

    private static ResultActions assertProblem(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    // ---- 목록과 상세 ----

    @Test
    void anonymousReadsTheListWithOnlyPublicFields() throws Exception { // RC-T029
        Instant ended = NOW.minusSeconds(60);
        long id = replay(owner, "첫 방송", ended);
        data.markPartial(id);

        String body = bodyOf(read("/recordings").andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Object>>read(body, "$")).containsOnlyKeys("items", "page", "size",
                        "totalElements", "totalPages").containsEntry("page", 0).containsEntry("size", 20)
                .containsEntry("totalElements", 1).containsEntry("totalPages", 1);
        Map<String, Object> item = JsonPath.read(body, "$.items[0]");
        assertThat(item).containsOnlyKeys("id", "broadcastId", "title", "ownerId", "ownerNickname", "startedAt",
                        "endedAt", "durationMs", "partial", "expiresAt")
                .containsEntry("title", "첫 방송").containsEntry("ownerNickname", "방송자")
                .containsEntry("durationMs", 2000).containsEntry("partial", true)
                .containsEntry("startedAt", ended.minusSeconds(3600).toString())
                .containsEntry("endedAt", ended.toString()).containsEntry("expiresAt", ended.plus(RETENTION).toString());
        assertThat(((Number) item.get("id")).longValue()).isEqualTo(id);
        assertThat(((Number) item.get("broadcastId")).longValue()).isEqualTo(broadcastOf(id));
        assertThat(((Number) item.get("ownerId")).longValue()).isEqualTo(owner);
        assertThat(body).doesNotContain("SIZE_LIMIT");
    }

    @Test
    void filteredItemsLeaveTheMetadataAndTheLaterPagesReachable() throws Exception { // RC-T080, RC-T035
        long gone = data.member("탈퇴", "WITHDRAWN");
        data.deleteBroadcast(broadcastOf(replay(owner, "삭제", NOW.minusSeconds(1))));
        replay(gone, "탈퇴", NOW.minusSeconds(2));
        replay(data.member("정지", "DISABLED"), "정지", NOW.minusSeconds(3));
        replay(owner, "보통", NOW.minusSeconds(4));

        ResultActions first = read("/recordings?page=0&size=2").andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.size").value(2));

        assertThat(titles(first)).isEmpty();
        assertThat(titles(read("/recordings?page=1&size=2"))).containsExactly("정지", "보통");
        assertThat(titles(read("/recordings?page=2&size=2"))).isEmpty();
    }

    @Test
    void expiredAndUnpublishedAndUnfilledReplaysAreNotListed() throws Exception { // RC-T038, RC-T081
        replay(owner, "만료", NOW.minus(RETENTION));
        long unfilled = data.published(data.broadcast(owner, "채우기 전", NOW), owner, null);
        data.recording(data.broadcast(owner, "처리 중", NOW), owner, ReplayFixtures.processed("PROCESSED"));
        assertThat(titles(read("/recordings"))).isEmpty();
        assertProblem(read("/recordings/" + unfilled), 404, "RECORDING_NOT_FOUND");

        assertThat(backfill.runOnce()).as("실제 Broadcast 계약으로 채운다").isTrue();

        assertThat(titles(read("/recordings"))).containsExactly("채우기 전");
        assertThat(jdbc.queryForObject("SELECT broadcast_ended_at FROM recordings WHERE id = ?", java.sql.Timestamp.class,
                unfilled).toInstant()).isEqualTo(NOW);
    }

    @Test
    void readsTheReplayOfABroadcast() throws Exception { // RC-T029
        long id = replay(owner, "이 방송", NOW);
        replay(owner, "다른 방송", NOW);
        long empty = data.broadcast(owner, "녹화 없음", NOW);

        assertThat(titles(read("/broadcasts/" + broadcastOf(id) + "/recordings"))).containsExactly("이 방송");
        assertThat(titles(read("/broadcasts/" + empty + "/recordings"))).isEmpty();
        data.deleteBroadcast(broadcastOf(id));
        assertProblem(read("/broadcasts/" + broadcastOf(id) + "/recordings"), 404, "BROADCAST_NOT_FOUND");
        assertProblem(read("/broadcasts/" + Long.MAX_VALUE + "/recordings"), 404, "BROADCAST_NOT_FOUND");
    }

    @Test
    void readsTheDetailWithTheTimeline() throws Exception { // RC-T030
        long id = replay(owner, "상세", NOW);
        data.timeline(id, 1, 1000, 2000, NOW.minusSeconds(10));
        data.timeline(id, 0, 0, 1000, NOW.minusSeconds(60));

        String body = bodyOf(read("/recordings/" + id).andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Object>>read(body, "$")).containsOnlyKeys("id", "broadcastId", "title", "ownerId",
                "ownerNickname", "startedAt", "endedAt", "durationMs", "partial", "expiresAt", "timeline")
                .containsEntry("partial", false);
        assertThat(JsonPath.<List<Map<String, Object>>>read(body, "$.timeline")).containsExactly(
                Map.of("videoStartMs", 0, "videoEndMs", 1000, "startedAt", NOW.minusSeconds(60).toString()),
                Map.of("videoStartMs", 1000, "videoEndMs", 2000, "startedAt", NOW.minusSeconds(10).toString()));
        assertThat(body).doesNotContain("live/", "processed/", "recordings/", ".mp4");
    }

    /** 볼 수 없는 이유가 응답으로 구분되지 않고, Storage에도 묻지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "/playback"})
    void everyInvisibleReplayIsTheSameNotFound(String suffix) throws Exception { // RC-T030, RC-T032, RC-T035, RC-T038
        long deleted = replay(owner, "삭제", NOW);
        data.deleteBroadcast(broadcastOf(deleted));
        List<Long> ids = new ArrayList<>(List.of(deleted, replay(data.member("탈퇴", "WITHDRAWN"), "탈퇴", NOW),
                replay(owner, "만료", NOW.minus(RETENTION)), Long.MAX_VALUE,
                data.recording(data.broadcast(owner, "처리됨", NOW), owner, ReplayFixtures.processed("PROCESSED"))));

        List<Map<String, Object>> bodies = new ArrayList<>();
        for (long id : ids) {
            bodies.add(withoutInstance(assertProblem(read("/recordings/" + id + suffix), 404, "RECORDING_NOT_FOUND")));
        }

        assertThat(bodies).containsOnly(bodies.get(0));
        assertThat(STORAGE.checkedPaths).isEmpty();
    }

    @Test
    void aFailedMemberLookupIsAnErrorNotAnEmptyList() throws Exception { // RC-T029
        long id = replay(owner, "방송", NOW);
        jdbc.execute("ALTER TABLE members RENAME TO members_unavailable");
        try {
            for (String path : List.of("/recordings", "/broadcasts/" + broadcastOf(id) + "/recordings",
                    "/recordings/" + id, "/recordings/" + id + "/playback")) {
                assertProblem(read(path), 500, "COMMON_INTERNAL_ERROR");
            }
        } finally {
            jdbc.execute("ALTER TABLE members_unavailable RENAME TO members");
        }
        assertThat(STORAGE.checkedPaths).isEmpty();
    }

    @Test
    void aMissingOwnerHidesOnlyThatReplay(CapturedOutput output) throws Exception { // RC-T029
        long broken = replay(987_654_321L, "방송자 없음", NOW);
        replay(owner, "보통", NOW.minusSeconds(1));

        assertThat(titles(read("/recordings"))).containsExactly("보통");
        assertProblem(read("/recordings/" + broken), 404, "RECORDING_NOT_FOUND");
        assertThat(output.getAll().lines().filter(line -> line.contains(" ERROR ") && line.contains("recordingId=" + broken)))
                .hasSize(2);
    }

    @Test
    void theNumberOfQueriesDoesNotGrowWithThePage() throws Exception { // RC-T029
        replay(owner, "0", NOW);
        long one = queries();
        for (int i = 1; i <= 19; i++) {
            replay(data.member("방송자" + i, "ACTIVE"), String.valueOf(i), NOW.minusSeconds(i));
        }
        assertThat(queries()).isEqualTo(one);
    }

    /** 통계는 컨텍스트 전체를 세므로 주기 작업의 쿼리가 섞일 수 있다. 더해지기만 하므로 여러 번 재어 가장 작은 값을 쓴다. */
    private long queries() throws Exception {
        long least = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            least = Math.min(least, countQueries());
        }
        return least;
    }

    private long countQueries() throws Exception {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long before = statistics.getPrepareStatementCount();
            read("/recordings?size=100").andExpect(status().isOk());
            return statistics.getPrepareStatementCount() - before;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    @ParameterizedTest
    @CsvSource({"?page=-1, COMMON_INVALID_INPUT", "?size=0, COMMON_INVALID_INPUT", "?size=101, COMMON_INVALID_INPUT",
            "?page=2147483647&size=2, COMMON_INVALID_INPUT", "?page=abc, COMMON_BAD_REQUEST"})
    void rejectsBadPages(String query, String code) throws Exception { // RC-T029
        long broadcast = data.broadcast(owner, "방송", NOW);
        assertProblem(read("/recordings" + query), 400, code);
        assertProblem(read("/broadcasts/" + broadcast + "/recordings" + query), 400, code);
    }

    // ---- 재생 ----

    @Test
    void issuesASignedUrlThatIsNotCached() throws Exception { // RC-T030, RC-T032, RC-T083
        long id = replay(owner, "재생", NOW);
        Instant before = Instant.now();

        String body = bodyOf(read("/recordings/" + id + "/playback").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")));

        Map<String, Object> response = JsonPath.read(body, "$");
        assertThat(response).containsOnlyKeys("url", "expiresAt");
        assertThat((String) response.get("url")).startsWith(STORAGE.endpoint() + "/replays/recordings/")
                .contains("X-Amz-Expires=3600", "X-Amz-Signature=").doesNotContain(SECRET_KEY);
        assertThat(Instant.parse((String) response.get("expiresAt"))).isBetween(before.plusSeconds(3598),
                Instant.now().plusSeconds(3600));
        assertThat(STORAGE.checkedPaths).hasSize(1);
    }

    @Test
    void theUrlDoesNotOutliveTheReplay() throws Exception { // RC-T032
        Instant expiry = Instant.now().plusSeconds(300).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        long id = replay(owner, "곧 만료", expiry.minus(RETENTION));

        String expiresAt = JsonPath.read(bodyOf(read("/recordings/" + id + "/playback").andExpect(status().isOk())),
                "$.expiresAt");

        assertThat(Instant.parse(expiresAt)).isBetween(expiry.minusSeconds(10), expiry);
    }

    @Test
    void tellsAMissingFileFromAnUnavailableStorage(CapturedOutput output) throws Exception { // RC-T033, RC-T083
        long id = replay(owner, "재생", NOW);
        STORAGE.answer = ReplayStorageStub.ABSENT;
        List<ResultActions> results = new ArrayList<>();
        results.add(assertProblem(read("/recordings/" + id + "/playback"), 404, "RECORDING_FILE_NOT_FOUND"));
        for (int status : new int[]{403, 404, 500, 503}) {
            STORAGE.answer = exchange -> ReplayStorageStub.respond(exchange, status,
                    "<Error><Code>Hidden" + status + "</Code></Error>");
            results.add(assertProblem(read("/recordings/" + id + "/playback"), 503, "RECORDING_STORAGE_UNAVAILABLE"));
        }
        for (ResultActions result : results) {
            assertThat(bodyOf(result)).doesNotContain("X-Amz", "Hidden", "replays", ".mp4", "127.0.0.1", ACCESS_KEY);
        }
        STORAGE.answer = ReplayStorageStub.PRESENT;
        read("/recordings/" + id + "/playback").andExpect(status().isOk());

        assertThat(output.getAll()).contains("recordingId=" + id).doesNotContain("X-Amz", ACCESS_KEY, SECRET_KEY,
                ReplayFixtures.token(broadcastOf(id)));
    }

    /** 자격을 확인한 뒤 커밋된 삭제와 겹친 요청은 허용 범위이고(RC-D082 (3)), 그다음 요청부터 막힌다. 확인하는 동안 DB 연결을 잡지 않는다. */
    @Test
    void aDeletionCommittedDuringTheCheckAffectsTheNextRequest() throws Exception { // RC-T035
        long id = replay(owner, "경쟁", NOW);
        AtomicBoolean released = new AtomicBoolean();
        STORAGE.answer = exchange -> {
            for (int i = 0; i < 100 && !released.get(); i++) { // 다른 주기 작업이 잠깐 쓰는 연결은 지나가게 둔다
                released.set(((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections() == 0);
                Thread.onSpinWait();
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000);
            }
            data.deleteBroadcast(broadcastOf(id));
            ReplayStorageStub.PRESENT.write(exchange);
        };

        read("/recordings/" + id + "/playback").andExpect(status().isOk());
        assertThat(released).as("객체를 확인하는 동안 쓰는 DB 연결이 없다").isTrue();
        assertProblem(read("/recordings/" + id + "/playback"), 404, "RECORDING_NOT_FOUND");
        assertThat(STORAGE.checkedPaths).hasSize(1);
    }

    // ---- 소유자 상태 ----

    private ResultActions ownerStatus(long broadcastId, long memberId) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcastId + "/recording/status")
                .with(TestAuthentications.member(memberId)));
    }

    @Test
    void theOwnerReadsTheStatusAndReasonWithoutCaching() throws Exception { // RC-T010, RC-T031, RC-T083
        long broadcast = data.broadcast(owner, "방송", NOW);
        long id = data.recording(broadcast, owner, ReplayFixtures.processed("WITHHELD") + ", hold_reason = 'LOST'");
        data.markPartial(id);

        String body = bodyOf(ownerStatus(broadcast, owner).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")));

        Map<String, Object> response = JsonPath.read(body, "$");
        assertThat(response).containsOnlyKeys("recordingId", "broadcastId", "status", "stopReason", "holdReason",
                        "expiresAt").containsEntry("status", "WITHHELD").containsEntry("stopReason", "SIZE_LIMIT")
                .containsEntry("holdReason", "LOST").containsEntry("expiresAt", null);
        assertThat(((Number) response.get("recordingId")).longValue()).isEqualTo(id);
    }

    @Test
    void theOwnerSeesNoFailureDetail() throws Exception { // RC-T031
        long broadcast = data.broadcast(owner, "방송", NOW);
        data.recording(broadcast, owner, ReplayFixtures.processed("FAILED")
                + ", failed_stage = 'MERGE', failed_elapsed_ms = 1234");
        assertThat(bodyOf(ownerStatus(broadcast, owner).andExpect(jsonPath("$.status").value("FAILED"))))
                .doesNotContain("MERGE", "1234");
    }

    /** 다른 회원의 응답은 녹화가 있든 없든 같다. */
    @Test
    void othersCannotTellWhetherThereIsARecording() throws Exception { // RC-T031
        long recorded = data.broadcast(owner, "방송", NOW);
        data.recording(recorded, owner, "");
        long empty = data.broadcast(owner, "방송", NOW);
        long other = data.member("타인", "ACTIVE");

        Map<String, Object> withRecording = withoutInstance(assertProblem(ownerStatus(recorded, other), 403, "AUTH_ACCESS_DENIED"));
        Map<String, Object> without = withoutInstance(assertProblem(ownerStatus(empty, other), 403, "AUTH_ACCESS_DENIED"));

        assertThat(withRecording).isEqualTo(without);
        assertProblem(read("/broadcasts/" + recorded + "/recording/status"), 401, "AUTH_UNAUTHENTICATED");
        assertProblem(ownerStatus(empty, owner), 404, "RECORDING_NOT_FOUND");
        data.deleteBroadcast(recorded);
        assertProblem(ownerStatus(recorded, owner), 404, "BROADCAST_NOT_FOUND");
        assertProblem(ownerStatus(recorded, other), 404, "BROADCAST_NOT_FOUND");
    }

    // ---- 공개 경로 ----

    /** 조회 GET 넷만 공개다. */
    @ParameterizedTest
    @CsvSource({"GET, /recordings, 200", "GET, /recordings/{id}, 200", "GET, /recordings/{id}/playback, 200",
            "GET, /broadcasts/{b}/recordings, 200", "GET, /broadcasts/{b}/recording/status, 401",
            "GET, /recordings/me, 401", "GET, /recordings/{id}/other, 401", "POST, /recordings, 401",
            "DELETE, /recordings/{id}, 401", "PUT, /recordings/{id}/playback, 401", "POST, /broadcasts/{b}/recordings, 401"})
    void onlyTheReadsArePublic(String method, String path, int expected) throws Exception {
        long id = replay(owner, "방송", NOW);
        String csrf = RealCsrf.issue(mockMvc);
        mockMvc.perform(request(HttpMethod.valueOf(method), "/api/v1" + path.replace("{id}", String.valueOf(id))
                .replace("{b}", String.valueOf(broadcastOf(id)))).with(RealCsrf.token(csrf)))
                .andExpect(status().is(expected));
    }

    @Test
    void anIdBeyondTheRangeIsABadRequest() throws Exception {
        assertProblem(read("/recordings/99999999999999999999"), 400, "COMMON_BAD_REQUEST");
        assertProblem(read("/recordings/99999999999999999999/playback"), 400, "COMMON_BAD_REQUEST");
        assertProblem(read("/broadcasts/99999999999999999999/recordings"), 400, "COMMON_BAD_REQUEST");
    }

    // ---- 단독 삭제(RC-T034, RC-D069) ----

    private ResultActions delete(long recordingId, long memberId) throws Exception {
        return mockMvc.perform(request(HttpMethod.DELETE, "/api/v1/recordings/" + recordingId)
                .with(TestAuthentications.member(memberId)).with(RealCsrf.token(RealCsrf.issue(mockMvc))));
    }

    @Test
    void theOwnerDeletesOnlyTheReplay() throws Exception {
        long id = replay(owner, "지울 방송", NOW);
        jdbc.update("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at) "
                + "VALUES (?, ?, gen_random_uuid(), 'TEXT', '채팅', now())", broadcastOf(id), owner);
        jdbc.update("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at) "
                + "VALUES (?, ?, '댓글', 0, now(), now())", broadcastOf(id), owner);
        delete(id, owner).andExpect(status().isNoContent()).andExpect(content().string(""));

        assertProblem(read("/recordings/" + id), 404, "RECORDING_NOT_FOUND");
        assertProblem(read("/recordings/" + id + "/playback"), 404, "RECORDING_NOT_FOUND");
        assertThat(titles(read("/recordings"))).isEmpty();
        assertThat(titles(read("/broadcasts/" + broadcastOf(id) + "/recordings"))).as("방송은 그대로다").isEmpty();
        assertThat(jdbc.queryForList("SELECT content FROM chat_messages UNION ALL SELECT content FROM comments "
                + "WHERE deleted_at IS NULL", String.class)).containsExactlyInAnyOrder("채팅", "댓글");
        assertProblem(delete(id, owner), 404, "RECORDING_NOT_FOUND");
        mockMvc.perform(get("/api/v1/broadcasts/" + broadcastOf(id) + "/recording/status")
                        .with(TestAuthentications.member(owner))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.holdReason").doesNotExist()).andExpect(jsonPath("$.expiresAt").doesNotExist());
    }

    @Test
    void expiredAndUnpublishedReplaysCanBeDeleted() throws Exception {
        delete(replay(owner, "만료", NOW.minus(RETENTION)), owner).andExpect(status().isNoContent());
        for (String status : List.of("PROCESSING", "PROCESSED")) {
            long id = data.recording(data.broadcast(owner, status, NOW), owner, ReplayFixtures.processed(status));
            delete(id, owner).andExpect(status().isNoContent());
        }
        long open = data.recording(data.broadcast(owner, "수집 중", NOW), owner, "");
        delete(open, owner).andExpect(status().isNoContent());
    }

    @Test
    void deletionIsRefusedWithoutRevealingHiddenReplays() throws Exception {
        long id = replay(owner, "보통", NOW);
        long hidden = data.recording(data.broadcast(owner, "처리 중", NOW), owner, ReplayFixtures.processed("PROCESSED"));
        long other = data.member("다른 회원", "ACTIVE");
        mockMvc.perform(request(HttpMethod.DELETE, "/api/v1/recordings/" + id)
                        .with(RealCsrf.token(RealCsrf.issue(mockMvc))))
                .andExpect(status().isUnauthorized());
        assertProblem(delete(id, other), 403, "AUTH_ACCESS_DENIED");
        assertThat(withoutInstance(assertProblem(delete(hidden, other), 404, "RECORDING_NOT_FOUND")))
                .isEqualTo(withoutInstance(assertProblem(delete(Long.MAX_VALUE, other), 404, "RECORDING_NOT_FOUND")));
        mockMvc.perform(request(HttpMethod.DELETE, "/api/v1/recordings/" + id)
                .with(TestAuthentications.member(owner))).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM recordings WHERE deleted_at IS NOT NULL", Integer.class))
                .isZero();
    }

    @Test
    void aReplayOfARunningBroadcastCannotBeDeleted() throws Exception {
        long broadcast = data.broadcast(owner, "방송 중", NOW);
        long id = data.recording(broadcast, owner, "");
        jdbc.update("UPDATE broadcasts SET status = 'LIVE', ended_at = NULL WHERE id = ?", broadcast);
        assertProblem(delete(id, owner), 409, "RECORDING_DELETE_NOT_ALLOWED");
    }

    /** 방송 삭제 신호는 실제 Broadcast 계약으로 확인한 뒤에만 녹화 삭제가 된다. */
    @Test
    void aBroadcastDeletionDeletesOnlyItsOwnReplay() throws Exception { // RC-T086
        long gone = replay(owner, "삭제한 방송", NOW);
        long kept = replay(owner, "남은 방송", NOW);
        data.deleteBroadcast(broadcastOf(gone));
        deletions.request(broadcastOf(gone));
        deletions.request(broadcastOf(kept));
        deletions.processRequested();
        assertThat(jdbc.queryForList("SELECT id FROM recordings WHERE deleted_at IS NOT NULL", Long.class))
                .containsExactly(gone);
        assertThat(titles(read("/recordings"))).containsExactly("남은 방송");
    }
}
