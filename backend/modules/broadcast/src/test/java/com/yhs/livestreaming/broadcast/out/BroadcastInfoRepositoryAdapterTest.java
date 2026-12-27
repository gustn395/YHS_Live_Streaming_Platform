package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.BroadcastInfoQueryService;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.broadcast.app.api.StartedBroadcast;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T082(방송 정보 단건·일괄 조회)·BC-T083(시작한 방송 조회)을 공개 계약 {@link BroadcastInfoQueryApi}부터 실제 PostgreSQL까지 확인한다
 * (BC-D080~BC-D082). 생성 SQL은 {@link CapturedSql}로 모아 조회 횟수와 읽는 컬럼을 본다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.broadcast.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({BroadcastInfoQueryService.class, BroadcastInfoRepositoryAdapter.class, BroadcastRepositoryAdapter.class,
        GlobalJpaConfig.class})
@Testcontainers
class BroadcastInfoRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T = Instant.parse("2026-12-01T05:00:00.000010Z");
    private static final Instant FAR = Instant.parse("2027-01-01T00:00:00Z");

    @Autowired
    private BroadcastInfoQueryApi api;

    @Autowired
    private BroadcastRepositoryAdapter broadcasts;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
    }

    // --- BC-T082 단건·일괄 조회

    @Test
    void 단건은_제목과_시각을_주고_시작_전이나_진행_중이면_없는_시각이_null이다() {
        long ready = insert("READY", null, false);
        long live = insert("LIVE", T, false);
        long interrupted = insert("INTERRUPTED", T, false);
        long ended = insert("ENDED", T, false);

        assertThat(api.findOverview(ready)).contains(new BroadcastOverview(ready, "방송 READY", null, null));
        assertThat(api.findOverview(live)).contains(new BroadcastOverview(live, "방송 LIVE", T, null));
        assertThat(api.findOverview(interrupted)).contains(new BroadcastOverview(interrupted, "방송 INTERRUPTED", T, null));
        assertThat(api.findOverview(ended)).contains(new BroadcastOverview(ended, "방송 ENDED", T, T.plusSeconds(3600)));
    }

    @Test
    void 단건은_삭제된_방송과_없는_방송을_구분하지_않고_비어_있다() {
        long deleted = insert("ENDED", T, true);

        assertThat(api.findOverview(deleted)).isEmpty();
        assertThat(api.findOverview(deleted + 1_000)).isEmpty();
    }

    @Test
    void 일괄은_삭제와_미존재를_빼고_같은_ID를_한_번만_SQL_한_번으로_준다() {
        long live = insert("LIVE", T, false);
        long ended = insert("ENDED", T, false);
        long deleted = insert("ENDED", T, true);
        CapturedSql.clear();

        List<BroadcastOverview> found = api.findOverviews(List.of(live, ended, live, deleted, deleted + 1_000));

        assertThat(found).extracting(BroadcastOverview::broadcastId).containsExactlyInAnyOrder(live, ended);
        assertThat(CapturedSql.statements()).hasSize(1);
        assertThat(selectedColumns()).containsExactly("id", "title", "started_at", "ended_at");
    }

    @Test
    void 일괄은_100개를_SQL_한_번으로_읽고_빈_입력은_SQL을_실행하지_않는다() {
        List<Long> ids = LongStream.range(0, 100).mapToObj(i -> insert("LIVE", T.plusSeconds(i), false)).toList();
        CapturedSql.clear();

        assertThat(api.findOverviews(ids)).extracting(BroadcastOverview::broadcastId)
                .containsExactlyInAnyOrderElementsOf(ids);
        assertThat(CapturedSql.statements()).hasSize(1);

        CapturedSql.clear();
        assertThat(api.findOverviews(List.of())).isEmpty();
        assertThat(CapturedSql.statements()).isEmpty();
    }

    // --- BC-T083 시작한 방송 조회

    @Test
    void 시작한_적_있는_방송만_상태와_관계없이_주고_필요한_컬럼만_읽는다() {
        insert("READY", null, false);
        insert("ENDED", T, true);
        long ended = insert("ENDED", T, false);
        long interrupted = insert("INTERRUPTED", T.plusSeconds(1), false);
        long live = insert("LIVE", T.plusSeconds(2), false);
        CapturedSql.clear();

        List<StartedBroadcast> found = api.findStartedBroadcasts(Instant.EPOCH, 0, FAR, 100);

        assertThat(found).containsExactly(
                new StartedBroadcast(ended, 7L, pathOf(ended), T, T.plusSeconds(3600)),
                new StartedBroadcast(interrupted, 7L, pathOf(interrupted), T.plusSeconds(1), null),
                new StartedBroadcast(live, 7L, pathOf(live), T.plusSeconds(2), null));
        assertThat(CapturedSql.statements()).hasSize(1);
        assertThat(selectedColumns()).containsExactly("id", "owner_id", "stream_path_id", "started_at", "ended_at");
    }

    @Test
    void 방송_ID가_아니라_시작_시각_순서로_주고_같은_시각이면_ID_순서다() {
        long createdFirstStartedLast = insert("LIVE", T.plusSeconds(10), false);
        long sameA = insert("LIVE", T, false);
        long sameB = insert("LIVE", T, false);

        assertThat(ids(api.findStartedBroadcasts(Instant.EPOCH, 0, FAR, 100)))
                .containsExactly(sameA, sameB, createdFirstStartedLast);
        // 먼저 만들고 늦게 시작한 방송은 ID가 커서보다 작아도 다음 페이지에 나온다
        assertThat(readAll(Instant.EPOCH, FAR, 1)).containsExactly(sameA, sameB, createdFirstStartedLast);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 100})
    void 같은_시각과_1마이크로초_차이가_페이지_경계에_걸려도_누락과_중복이_없다(int limit) {
        List<Long> expected = List.of(insert("LIVE", T, false), insert("LIVE", T, false), insert("LIVE", T, false),
                insert("LIVE", T.plus(1, ChronoUnit.MICROS), false), insert("LIVE", T.plus(1, ChronoUnit.MICROS), false),
                insert("LIVE", T.plus(2, ChronoUnit.MICROS), false));

        assertThat(readAll(Instant.EPOCH, FAR, limit)).containsExactlyElementsOf(expected);
    }

    @Test
    void 임의의_시각부터_다시_읽으면_그_시각에_시작한_방송을_포함한다() {
        insert("LIVE", T.minus(1, ChronoUnit.MICROS), false);
        long atT = insert("LIVE", T, false);
        long after = insert("LIVE", T.plus(1, ChronoUnit.MICROS), false);

        assertThat(ids(api.findStartedBroadcasts(T, 0, FAR, 100))).containsExactly(atT, after);
    }

    @Test
    void 상한_직전은_포함하고_상한과_같은_시각과_직후는_제외한다() {
        long before = insert("LIVE", T.minus(1, ChronoUnit.MICROS), false);
        insert("LIVE", T, false);
        insert("LIVE", T.plus(1, ChronoUnit.MICROS), false);

        assertThat(ids(api.findStartedBroadcasts(Instant.EPOCH, 0, T, 100))).containsExactly(before);
    }

    /** 마이크로초 미만이 0, 반올림하면 내려가는 값(400ns), 올라가는 값(500·600·999ns) 모두 정규화한 T를 경계로 두 회차가 이어져야 한다. */
    @ParameterizedTest
    @ValueSource(ints = {0, 400, 500, 600, 999})
    void 이전_회차_상한을_다음_회차_시작으로_쓰면_마이크로초_미만이_섞여도_누락과_중복이_없다(int extraNanos) {
        long before = insert("LIVE", T.minus(1, ChronoUnit.MICROS), false);
        long atT = insert("LIVE", T, false);
        long after = insert("LIVE", T.plus(1, ChronoUnit.MICROS), false);
        Instant boundary = T.plusNanos(extraNanos);

        assertThat(readAll(Instant.EPOCH, boundary, 1)).containsExactly(before);
        assertThat(readAll(boundary, FAR, 1)).containsExactly(atT, after);
    }

    /** 최초 커서 (EPOCH, 0)의 전제(BC-D082 (5)): 도메인과 IDENTITY로 만든 방송은 ID가 1 이상이고 시작 시각이 마이크로초 단위다. */
    @Test
    void 앱이_만든_방송은_최초_커서의_전제를_충족하고_마지막_행을_커서로_그대로_쓸_수_있다() {
        Instant now = Instant.parse("2026-12-01T05:00:00.123456789Z");
        Broadcast broadcast = Broadcast.create(7L, "제목", null, "a".repeat(32));
        broadcast.start(UUID.randomUUID(), now);
        long id = broadcasts.save(broadcast).getId();

        StartedBroadcast found = api.findStartedBroadcasts(Instant.EPOCH, 0, FAR, 1).get(0);

        assertThat(id).isPositive();
        assertThat(found.broadcastId()).isEqualTo(id);
        assertThat(found.startedAt()).isEqualTo(Instant.parse("2026-12-01T05:00:00.123456Z")).isAfter(Instant.EPOCH);
        assertThat(api.findStartedBroadcasts(found.startedAt(), found.broadcastId(), FAR, 1)).isEmpty();
    }

    /** 마지막 행의 두 값을 그대로 넘겨 끝까지 읽는다. */
    private List<Long> readAll(Instant from, Instant before, int limit) {
        List<Long> read = new ArrayList<>();
        Instant afterStartedAt = from;
        long afterId = 0;
        while (true) {
            List<StartedBroadcast> page = api.findStartedBroadcasts(afterStartedAt, afterId, before, limit);
            if (page.isEmpty()) {
                return read;
            }
            assertThat(page).hasSizeLessThanOrEqualTo(limit);
            read.addAll(ids(page));
            assertThat(read).as("같은 행을 다시 읽으면 끝나지 않는다").doesNotHaveDuplicates();
            StartedBroadcast last = page.get(page.size() - 1);
            afterStartedAt = last.startedAt();
            afterId = last.broadcastId();
        }
    }

    private static List<Long> ids(List<StartedBroadcast> page) {
        return page.stream().map(StartedBroadcast::broadcastId).toList();
    }

    private long insert(String status, Instant startedAt, boolean deleted) {
        var started = startedAt == null ? null : startedAt.atOffset(ZoneOffset.UTC);
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at)
                SELECT 7, '방송 ' || s.status, md5(gen_random_uuid()::text), s.status,
                       CASE WHEN s.status <> 'READY' THEN gen_random_uuid() END, s.started,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '60 seconds' END,
                       CASE WHEN s.status = 'INTERRUPTED' THEN s.started + interval '240 seconds' END,
                       CASE WHEN s.status = 'ENDED' THEN s.started + interval '1 hour' END,
                       CASE WHEN s.deleted THEN now() END, 0, now(), now()
                FROM (SELECT ?::varchar AS status, ?::timestamptz AS started, ?::boolean AS deleted) s
                RETURNING id
                """, Long.class, status, started, deleted);
    }

    private String pathOf(long id) {
        return jdbc.queryForObject("SELECT stream_path_id FROM broadcasts WHERE id = ?", String.class, id);
    }

    /** 마지막으로 실행한 SQL의 SELECT 목록에서 별칭을 뗀 컬럼 이름. */
    private static List<String> selectedColumns() {
        List<String> queries = CapturedSql.broadcastQueries();
        String sql = queries.get(queries.size() - 1).toLowerCase();
        String select = sql.substring("select ".length(), sql.indexOf(" from "));
        return Arrays.stream(select.split(",")).map(column -> column.substring(column.indexOf('.') + 1)).toList();
    }
}
