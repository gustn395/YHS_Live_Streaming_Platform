package com.yhs.livestreaming.broadcast.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.ExpiryTarget;
import com.yhs.livestreaming.broadcast.app.ReconcileTarget;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.broadcast.domain.TransitionOutcome;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.StaleObjectStateException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * BC-T038: 저장·재조회 왕복, 시간 정밀도, 낙관적 잠금(BC-D021). BC-T004·BC-T005 영속성: 논리 삭제 제외 조회, 내 방송 페이지 정렬(BC-D025).
 * BC-T006·BC-T007 영속성: 공개 목록 노출·정렬·검색·Content·Count 일치(BC-D031~BC-D033). 각 save가 자기 트랜잭션에서 커밋되도록 테스트 트랜잭션을 끈다
 * (같은 영속성 컨텍스트에 남으면 낡은 사본을 만들 수 없다). Hibernate는 ddl-auto=validate라 엔티티와 DDL이 다르면 컨텍스트가 뜨지 않는다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.yhs.livestreaming.broadcast.out.CapturedSql"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({BroadcastRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class BroadcastRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T05:00:00.123456789Z");
    private static final UUID SESSION_A = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID SESSION_B = UUID.fromString("00000000-0000-4000-8000-00000000000b");

    @Autowired
    private BroadcastRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
    }

    private static Broadcast newBroadcast(String pathId) {
        return Broadcast.create(7L, "제목", null, pathId);
    }

    @Test
    void savesReadyAndReloadsAllFields() {
        Broadcast saved = repository.save(newBroadcast("a".repeat(32)));

        Broadcast loaded = repository.findById(saved.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(BroadcastStatus.READY);
        assertThat(loaded.getOwnerId()).isEqualTo(7L);
        assertThat(loaded.getStreamPathId()).isEqualTo("a".repeat(32));
        assertThat(loaded.getVersion()).isZero();
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();
    }

    @Test
    void interruptedTimesSurviveRoundTripAndDeadlineBoundaryHoldsAfterReload() {
        Broadcast b = repository.save(newBroadcast("b".repeat(32)));
        b.start(SESSION_A, T0);
        b = repository.save(b);
        b.interrupt(SESSION_A, T0.plusSeconds(10));
        Broadcast saved = repository.save(b);

        Broadcast reloaded = repository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(reloaded.getStartedAt()).isEqualTo(T0.truncatedTo(ChronoUnit.MICROS));
        assertThat(reloaded.getInterruptedAt()).isEqualTo(T0.plusSeconds(10).truncatedTo(ChronoUnit.MICROS));
        assertThat(reloaded.getReconnectDeadlineAt()).isEqualTo(reloaded.getInterruptedAt().plus(Broadcast.RECONNECT_GRACE));
        assertThat(reloaded.getActiveStreamSessionId()).isEqualTo(SESSION_A);

        Instant deadline = reloaded.getReconnectDeadlineAt();
        // 사용한 세션 이력은 지연 로딩이라 전이는 서비스처럼 트랜잭션 안에서 한다(BC-D059).
        inTransaction(() -> {
            Broadcast managed = repository.findById(saved.getId()).orElseThrow();
            assertThat(managed.resume(SESSION_B, deadline)).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(managed.resume(SESSION_B, deadline.minus(1, ChronoUnit.MICROS))).isEqualTo(TransitionOutcome.CHANGED);
        });

        Broadcast afterResume = repository.findById(saved.getId()).orElseThrow();
        assertThat(afterResume.getStatus()).isEqualTo(BroadcastStatus.LIVE);
        assertThat(afterResume.getActiveStreamSessionId()).isEqualTo(SESSION_B);
        assertThat(afterResume.getReconnectDeadlineAt()).isNull();
        assertThat(afterResume.getInterruptedAt()).isEqualTo(T0.plusSeconds(10).truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    void staleCopyFailsWithOptimisticLock() {
        Long id = repository.save(newBroadcast("c".repeat(32))).getId();
        Broadcast stale = repository.findById(id).orElseThrow();

        inTransaction(() -> repository.findById(id).orElseThrow().start(SESSION_A, T0));
        assertThat(repository.findById(id).orElseThrow().getVersion()).isEqualTo(1L);

        // 낡은 사본(version 0)의 저장. 지연 로딩 이력을 건드리지 않는 변경으로 낙관적 잠금만 본다.
        stale.updateDetails("낡은 사본", null);
        assertThatThrownBy(() -> repository.save(stale))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class)
                .hasRootCauseInstanceOf(StaleObjectStateException.class);

        Broadcast current = repository.findById(id).orElseThrow();
        assertThat(current.getActiveStreamSessionId()).isEqualTo(SESSION_A);
        assertThat(current.getVersion()).isEqualTo(1L);
    }

    @Test
    void endedStateRoundTrips() {
        Broadcast b = repository.save(newBroadcast("d".repeat(32)));
        b.start(SESSION_A, T0);
        b.end(T0.plusSeconds(30));
        Broadcast saved = repository.save(b);

        Broadcast reloaded = repository.findById(saved.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(reloaded.getEndedAt()).isEqualTo(T0.plusSeconds(30).truncatedTo(ChronoUnit.MICROS));
        assertThat(reloaded.end(T0.plusSeconds(40))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);
    }

    /** 논리 삭제 Fixture(BC-D014): 도메인 삭제 메서드는 BC-W03에서 생기므로 SQL로 READY 방송에 deleted_at을 기록한다. */
    private void markDeleted(Long id) {
        jdbc.update("UPDATE broadcasts SET deleted_at = now() WHERE id = ?", id);
    }

    @Test
    void findActiveByIdExcludesLogicallyDeleted() { // BC-T004
        Long active = repository.save(newBroadcast("e".repeat(32))).getId();
        Long deleted = repository.save(newBroadcast("f".repeat(32))).getId();
        markDeleted(deleted);

        assertThat(repository.findActiveById(active)).isPresent();
        assertThat(repository.findActiveById(deleted)).isEmpty();
        assertThat(repository.findActiveById(Long.MAX_VALUE)).isEmpty();
    }

    @Test
    void findActiveByStreamPathIdExcludesLogicallyDeleted() { // BC-T077
        Long active = repository.save(newBroadcast("7".repeat(32))).getId();
        Long deleted = repository.save(newBroadcast("8".repeat(32))).getId();
        markDeleted(deleted);

        assertThat(repository.findActiveByStreamPathId("7".repeat(32))).get().extracting(Broadcast::getId)
                .isEqualTo(active);
        assertThat(repository.findActiveByStreamPathId("8".repeat(32))).isEmpty();
        assertThat(repository.findActiveByStreamPathId("9".repeat(32))).isEmpty();
    }

    @Test
    void findActiveByOwnerReturnsOwnPagesNewestFirstWithIdTieBreak() { // BC-T005
        Long b1 = repository.save(Broadcast.create(7L, "1", null, "1".repeat(32))).getId();
        Long b2 = repository.save(Broadcast.create(7L, "2", null, "2".repeat(32))).getId();
        Long b3 = repository.save(Broadcast.create(7L, "3", null, "3".repeat(32))).getId();
        Long b4 = repository.save(Broadcast.create(7L, "4", null, "4".repeat(32))).getId();
        Long deleted = repository.save(Broadcast.create(7L, "삭제", null, "5".repeat(32))).getId();
        repository.save(Broadcast.create(8L, "타인", null, "6".repeat(32)));
        markDeleted(deleted);
        // b2·b3는 같은 createdAt(id 내림차순으로 안정 정렬), b4는 가장 오래됨, b1은 가장 최근
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 03:00:00+00' WHERE id IN (?, ?)", b2, b3);
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 02:00:00+00' WHERE id = ?", b4);
        jdbc.update("UPDATE broadcasts SET created_at = TIMESTAMPTZ '2026-12-02 04:00:00+00' WHERE id IN (?, ?)", b1,
                deleted);

        Page<Broadcast> first = repository.findActiveByOwner(7L, 0, 3);
        Page<Broadcast> last = repository.findActiveByOwner(7L, 1, 3);
        Page<Broadcast> beyond = repository.findActiveByOwner(7L, 2, 3);

        assertThat(ids(first)).containsExactly(b1, Math.max(b2, b3), Math.min(b2, b3));
        assertThat(ids(last)).containsExactly(b4);
        assertThat(beyond.getContent()).isEmpty();
        assertThat(first.getTotalElements()).isEqualTo(4);
        assertThat(first.getTotalPages()).isEqualTo(2);
        assertThat(repository.findActiveByOwner(9L, 0, 20).getTotalElements()).isZero();
    }

    private static List<Long> ids(Page<Broadcast> page) {
        return page.getContent().stream().map(Broadcast::getId).toList();
    }

    // ---- 공개 목록(BC-T006·BC-T007, BC-D031~BC-D033) ----

    private int pathSeq;

    private String nextPath() {
        return String.format("%032d", ++pathSeq);
    }

    private Long ready(String title) {
        return repository.save(Broadcast.create(7L, title, null, nextPath())).getId();
    }

    private Long live(String title, Instant startedAt) {
        Broadcast b = Broadcast.create(7L, title, null, nextPath());
        b.start(UUID.randomUUID(), startedAt);
        return repository.save(b).getId();
    }

    private Long interrupted(String title, Instant startedAt) {
        Broadcast b = Broadcast.create(7L, title, null, nextPath());
        UUID session = UUID.randomUUID();
        b.start(session, startedAt);
        b.interrupt(session, startedAt.plusSeconds(1));
        return repository.save(b).getId();
    }

    private Long ended(String title, Instant startedAt) {
        Broadcast b = Broadcast.create(7L, title, null, nextPath());
        b.start(UUID.randomUUID(), startedAt);
        b.end(startedAt.plusSeconds(1));
        return repository.save(b).getId();
    }

    @Test
    void publicListShowsOnlyLiveAndInterruptedExcludingDeleted() { // BC-T006, BC-T013 목록 제외
        Long live = live("라이브", T0);
        Long interrupted = interrupted("중단", T0);
        ready("준비");
        ended("종료", T0);
        Long deletedReady = ready("삭제 준비");
        Long deletedEnded = ended("삭제 종료", T0);
        markDeleted(deletedReady);
        markDeleted(deletedEnded);

        Page<Broadcast> page = repository.findPublic(null, 0, 20);

        assertThat(ids(page)).containsExactly(live, interrupted);
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    @Test
    void publicListOrdersLiveFirstThenStartedAtThenIdAndPagesStably() { // BC-T006·BC-T007
        Long oldLive = live("1", T0);
        Long newLive = live("2", T0.plusSeconds(10));
        Long sameA = live("3", T0.plusSeconds(5));
        Long sameB = live("4", T0.plusSeconds(5));
        Long newestInterrupted = interrupted("5", T0.plusSeconds(100));

        List<Long> expected = List.of(newLive, Math.max(sameA, sameB), Math.min(sameA, sameB), oldLive,
                newestInterrupted);
        assertThat(ids(repository.findPublic(null, 0, 20))).containsExactlyElementsOf(expected);

        // 같은 데이터 상태에서 페이지를 이어 붙이면 전체 순서와 같다(중복·누락 없음)
        Page<Broadcast> p0 = repository.findPublic(null, 0, 2);
        Page<Broadcast> p1 = repository.findPublic(null, 1, 2);
        Page<Broadcast> p2 = repository.findPublic(null, 2, 2);
        assertThat(Stream.of(p0, p1, p2).flatMap(p -> ids(p).stream()).toList())
                .containsExactlyElementsOf(expected);
        assertThat(p0.getTotalElements()).isEqualTo(5);
        assertThat(p0.getTotalPages()).isEqualTo(3);
        assertThat(repository.findPublic(null, 3, 2).getContent()).isEmpty();
    }

    @Test
    void keywordMatchesTitleIgnoringCase() { // BC-T007(BC-D032)
        Long java = live("Java 라이브", T0);
        Long upper = live("오늘의 JAVA 강의", T0.plusSeconds(1));
        live("자바", T0.plusSeconds(2));

        Page<Broadcast> page = repository.findPublic("java", 0, 20);

        assertThat(ids(page)).containsExactlyInAnyOrder(java, upper);
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    @Test
    void keywordWildcardCharactersAreSearchedLiterally() { // BC-T007(BC-D032)
        Long percent = live("100% 달성", T0);
        live("1000 달성", T0.plusSeconds(1));
        Long underscore = live("a_b", T0.plusSeconds(2));
        live("axb", T0.plusSeconds(3));
        Long backslash = live("c\\d", T0.plusSeconds(4));
        live("cd", T0.plusSeconds(5));

        assertThat(ids(repository.findPublic("%", 0, 20))).containsExactly(percent);
        assertThat(ids(repository.findPublic("_", 0, 20))).containsExactly(underscore);
        assertThat(ids(repository.findPublic("\\", 0, 20))).containsExactly(backslash);
        assertThat(repository.findPublic("%", 0, 20).getTotalElements()).isEqualTo(1);
        assertThat(repository.findPublic("_", 0, 20).getTotalElements()).isEqualTo(1);
        assertThat(repository.findPublic("\\", 0, 20).getTotalElements()).isEqualTo(1);
    }

    @Test
    void countQueryAppliesSameFiltersAsContentQuery() { // BC-T007: Content·Count 필터 일치
        live("공통 1", T0);
        live("공통 2", T0.plusSeconds(1));
        interrupted("공통 3", T0.plusSeconds(2));
        live("다른 제목", T0.plusSeconds(3));
        ready("공통 준비");
        Long deleted = ended("공통 삭제", T0);
        markDeleted(deleted);

        Page<Broadcast> searched = repository.findPublic("공통", 0, 2);
        Page<Broadcast> all = repository.findPublic(null, 0, 2);

        assertThat(searched.getContent()).hasSize(2);
        assertThat(searched.getTotalElements()).isEqualTo(3);
        assertThat(all.getContent()).hasSize(2);
        assertThat(all.getTotalElements()).isEqualTo(4);
    }

    @Test
    void searchQueryUsesIlikeWithEscapeAndBindsKeyword() { // BC-D032: 실제 생성 SQL·바인딩
        live("검색어바인딩", T0);
        CapturedSql.clear();

        repository.findPublic("검색어바인딩", 0, 20);

        List<String> sql = CapturedSql.broadcastQueries();
        assertThat(sql).isNotEmpty();
        String content = sql.get(0).toLowerCase();
        assertThat(content).contains(" ilike ?").contains("escape '\\'").doesNotContain("검색어바인딩");
    }

    // ---- 사용한 세션 이력 (BC-D059, BC-T066) ----

    @Test
    void resumeUpdatesVersionOnceThenInsertsOnlyTheNewSessionRow() {
        Long id = repository.save(newBroadcast("e".repeat(32))).getId();
        inTransaction(() -> repository.findById(id).orElseThrow().start(SESSION_A, T0));
        inTransaction(() -> repository.findById(id).orElseThrow().interrupt(SESSION_A, T0.plusSeconds(10)));
        assertThat(repository.findById(id).orElseThrow().getVersion()).isEqualTo(2L);
        CapturedSql.clear();

        inTransaction(() -> assertThat(repository.findById(id).orElseThrow().resume(SESSION_B, T0.plusSeconds(20)))
                .isEqualTo(TransitionOutcome.CHANGED));

        List<String> writes = CapturedSql.statements().stream().map(String::toLowerCase)
                .filter(sql -> sql.startsWith("update") || sql.startsWith("insert") || sql.startsWith("delete")).toList();
        assertThat(writes).hasSize(2);
        assertThat(writes.get(0)).startsWith("update broadcasts").contains("version=?");
        assertThat(writes.get(1)).startsWith("insert into broadcast_stream_sessions");
        assertThat(repository.findById(id).orElseThrow().getVersion()).isEqualTo(3L); // 전이당 1회
        assertThat(jdbc.queryForList("SELECT stream_session_id FROM broadcast_stream_sessions WHERE broadcast_id = ? "
                + "ORDER BY used_at", UUID.class, id)).containsExactly(SESSION_A, SESSION_B);
    }

    @Test
    void startWritesHistoryRowWithTransitionTime() {
        Broadcast b = newBroadcast("f".repeat(32));
        b.start(SESSION_A, T0);
        Long id = repository.save(b).getId();

        assertThat(jdbc.queryForObject("SELECT used_at FROM broadcast_stream_sessions WHERE broadcast_id = ? AND "
                + "stream_session_id = ?", java.sql.Timestamp.class, id, SESSION_A).toInstant())
                .isEqualTo(T0.truncatedTo(ChronoUnit.MICROS));
        assertThat(repository.findById(id).orElseThrow().getVersion()).isZero();
    }

    // ---- PR #82 CodeRabbit 2차: 생명주기 명령의 방송·이력 단일 조회 ----

    @Test
    void findActiveWithSessionsByIdLoadsReadyWithoutHistoryAndExcludesDeleted() {
        Long ready = repository.save(newBroadcast("a".repeat(32))).getId();
        Long deleted = repository.save(newBroadcast("b".repeat(32))).getId();
        markDeleted(deleted);

        inTransaction(() -> {
            Broadcast found = repository.findActiveWithSessionsById(ready).orElseThrow(); // 이력 0건도 조회(LEFT JOIN)
            assertThat(found.getStatus()).isEqualTo(BroadcastStatus.READY);
            assertThat(found.hasUsedStreamSession(SESSION_A)).isFalse();
        });
        assertThat(repository.findActiveWithSessionsById(deleted)).isEmpty();
        assertThat(repository.findActiveWithSessionsById(Long.MAX_VALUE)).isEmpty();
    }

    @Test
    void findActiveWithSessionsByIdReadsBroadcastAndHistoryInOneStatementWithoutReloading() {
        Long id = repository.save(newBroadcast("c".repeat(32))).getId();
        inTransaction(() -> repository.findById(id).orElseThrow().start(SESSION_A, T0));
        inTransaction(() -> repository.findById(id).orElseThrow().interrupt(SESSION_A, T0.plusSeconds(10)));
        inTransaction(() -> repository.findById(id).orElseThrow().resume(SESSION_B, T0.plusSeconds(20)));

        inTransaction(() -> {
            CapturedSql.clear();
            Broadcast found = repository.findActiveWithSessionsById(id).orElseThrow();
            assertThat(found.hasUsedStreamSession(SESSION_A)).isTrue();
            assertThat(found.hasUsedStreamSession(SESSION_B)).isTrue();
            assertThat(found.end(T0.plusSeconds(30))).isEqualTo(TransitionOutcome.CHANGED);

            List<String> reads = CapturedSql.statements().stream().map(String::toLowerCase)
                    .filter(sql -> sql.startsWith("select")).toList();
            assertThat(reads).singleElement().satisfies(sql -> assertThat(sql)
                    .contains("from broadcasts").contains("left join broadcast_stream_sessions"));
        });
    }

    // ---- 자동 종료·대사 조회 (BC-W10, BC-D062·BC-D063·BC-D066) ----

    /** 마감이 지정한 시각이 되도록 시작(마감 - 240초)·중단(마감 - 180초)한 방송. */
    private Long interruptedWithDeadline(Instant deadline) {
        Broadcast b = Broadcast.create(7L, "중단", null, nextPath());
        UUID session = UUID.randomUUID();
        b.start(session, deadline.minusSeconds(240));
        b.interrupt(session, deadline.minusSeconds(180));
        return repository.save(b).getId();
    }

    @Test
    void expiredInterruptedAreDueOnlyOrderedByDeadlineThenIdUpToLimit() { // BC-T023·T069
        Instant now = T0.plusSeconds(3_600).truncatedTo(ChronoUnit.MICROS);
        Long late = interruptedWithDeadline(now.minusSeconds(10));
        Long tieFirst = interruptedWithDeadline(now.minusSeconds(100));
        Long tieSecond = interruptedWithDeadline(now.minusSeconds(100));
        Long exactlyNow = interruptedWithDeadline(now);
        interruptedWithDeadline(now.plusNanos(1_000)); // 아직 마감 전
        live("라이브", T0);
        ended("종료", T0);

        List<ExpiryTarget> found = repository.findExpiredInterrupted(now, null, 100);

        assertThat(found).extracting(ExpiryTarget::broadcastId).containsExactly(tieFirst, tieSecond, late, exactlyNow);
        assertThat(found.get(0).reconnectDeadlineAt()).isEqualTo(now.minusSeconds(100));
        assertThat(repository.findExpiredInterrupted(now, null, 2)).extracting(ExpiryTarget::broadcastId)
                .containsExactly(tieFirst, tieSecond);
    }

    @Test
    void keysetPagesContinueAfterLastReadRowWithIdTieBreakWithoutGapOrDuplicate() { // BC-T069, CodeRabbit R4
        Instant now = T0.plusSeconds(3_600).truncatedTo(ChronoUnit.MICROS);
        List<Long> expected = new ArrayList<>();
        expected.add(interruptedWithDeadline(now.minusSeconds(300)));
        for (int i = 0; i < 4; i++) {
            expected.add(interruptedWithDeadline(now.minusSeconds(200))); // 같은 마감 4건이 페이지 경계를 넘는다
        }
        expected.add(interruptedWithDeadline(now.minusSeconds(100)));
        interruptedWithDeadline(now.plusSeconds(1)); // 마감 전

        List<Long> read = new ArrayList<>();
        List<Integer> pageSizes = new ArrayList<>();
        ExpiryTarget cursor = null;
        List<ExpiryTarget> page;
        do {
            page = repository.findExpiredInterrupted(now, cursor, 2);
            pageSizes.add(page.size());
            page.forEach(target -> read.add(target.broadcastId()));
            cursor = page.isEmpty() ? cursor : page.get(page.size() - 1); // 마지막으로 읽은 행
        } while (page.size() == 2);

        assertThat(read).isEqualTo(expected);
        assertThat(pageSizes).containsExactly(2, 2, 2, 0);
    }

    @Test
    void idLookupsAreSplitIntoChunksOfAtMostOneThousandIds() { // CodeRabbit R4·R5
        Instant deadline = T0.plusSeconds(500).truncatedTo(ChronoUnit.MICROS);
        Long interrupted = interruptedWithDeadline(deadline);
        Long live = live("라이브", T0);
        UUID liveSession = repository.findById(live).orElseThrow().getActiveStreamSessionId();
        List<Long> ids = new ArrayList<>();
        for (long fake = 1; fake <= 2_498; fake++) {
            ids.add(Long.MAX_VALUE - fake); // 없는 방송
        }
        ids.add(1_200, interrupted); // 두 번째 묶음
        ids.add(live); // 세 번째 묶음
        assertThat(ids).hasSize(2_500);

        CapturedSql.clear();
        assertThat(repository.findInterruptedAmong(ids)).containsExactly(new ExpiryTarget(interrupted, deadline));
        assertThat(bindCounts(CapturedSql.broadcastQueries())).containsExactly(1_000L, 1_000L, 500L);

        CapturedSql.clear();
        assertThat(repository.findLiveAmong(ids)).containsExactly(new ReconcileTarget(live, liveSession));
        assertThat(bindCounts(CapturedSql.broadcastQueries())).containsExactly(1_000L, 1_000L, 500L);
    }

    private static List<Long> bindCounts(List<String> statements) {
        return statements.stream().map(sql -> sql.chars().filter(c -> c == '?').count()).toList();
    }

    @Test
    void interruptedAmongReturnsCurrentDeadlinesOfInterruptedOnly() { // BC-T068: 소멸 대상 기록 제거용
        Instant deadline = T0.plusSeconds(500).truncatedTo(ChronoUnit.MICROS);
        Long interrupted = interruptedWithDeadline(deadline);
        Long live = live("라이브", T0);

        assertThat(repository.findInterruptedAmong(List.of(interrupted, live, Long.MAX_VALUE)))
                .containsExactly(new ExpiryTarget(interrupted, deadline));
        assertThat(repository.findInterruptedAmong(List.of())).isEmpty();
    }

    @Test
    void liveTargetsCarryCurrentSession() { // BC-T025
        Long live = repository.save(newBroadcast(nextPath())).getId();
        inTransaction(() -> repository.findById(live).orElseThrow().start(SESSION_A, T0));
        Long otherLive = live("라이브", T0);
        Long interrupted = interruptedWithDeadline(T0.plusSeconds(500));
        ready("준비");

        assertThat(repository.findLiveTargets()).extracting(ReconcileTarget::broadcastId)
                .containsExactlyInAnyOrder(live, otherLive);
        assertThat(repository.findLiveAmong(List.of(live, interrupted)))
                .containsExactly(new ReconcileTarget(live, SESSION_A));
        assertThat(repository.findLiveAmong(List.of())).isEmpty();
    }

    @Test
    void liveAfterReadsActiveLiveBroadcastsInIdOrderByBatch() { // BC-T078
        Long first = live("라이브1", T0.plusSeconds(30));
        Long second = repository.save(newBroadcast(nextPath())).getId();
        inTransaction(() -> repository.findById(second).orElseThrow().start(SESSION_A, T0));
        Long third = live("라이브3", T0);
        interruptedWithDeadline(T0.plusSeconds(500));
        ready("준비");

        assertThat(repository.findLiveAfter(0, 2)).extracting(ReconcileTarget::broadcastId)
                .containsExactly(first, second);
        assertThat(repository.findLiveAfter(first, 1)).containsExactly(new ReconcileTarget(second, SESSION_A));
        assertThat(repository.findLiveAfter(second, 2)).extracting(ReconcileTarget::broadcastId).containsExactly(third);
        assertThat(repository.findLiveAfter(third, 2)).isEmpty();
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }
}
