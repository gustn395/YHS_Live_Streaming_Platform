package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.app.api.LiveBroadcast;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 대사 한 주기(ST-D039~ST-D041): ST-T022(신호 보정), ST-T024(남은 송출 차단), ST-T047(공정성·격리·로그), ST-T048(남은 LIVE).
 * 신호 처리·종료는 실제 구현을 쓰고 저장소·broadcast·미디어 서버만 대역이다. 실제 커밋 경쟁은 PostgreSQL 통합 테스트가 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class StreamReconciliationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final long OWNER = 20L;

    private final Sessions sessions = new Sessions();
    private final Broadcasts broadcasts = new Broadcasts();
    private final Media media = new Media();
    private final StreamReconciliationService service = service();

    private StreamReconciliationService service() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        TransactionOperations transactions = TransactionOperations.withoutTransaction();
        return new StreamReconciliationService(sessions, broadcasts, broadcasts, media, media,
                new PublishSignalService(sessions, broadcasts, broadcasts, media, clock, transactions),
                new StreamStopService(broadcasts, sessions, media, clock, transactions), clock, transactions);
    }

    // ---- 만료 정리 (ST-D039 (4)) ----

    @Test
    void expiredPreparingFailsEvenWhileMediaServerIsDown() {
        StreamSession expired = preparing(1, NOW);
        StreamSession fresh = preparing(2, NOW.plusSeconds(1));
        StreamSession connected = session(3, StreamSessionStatus.ACTIVE);
        media.lookup = id -> PublishSessionState.UNAVAILABLE;
        media.listed = null;

        service.reconcile();

        assertThat(expired.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(fresh.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(connected.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    @Test
    void expiredPreparingIsLimitedPerCycle() {
        List<StreamSession> expired = IntStream.rangeClosed(1, 150).mapToObj(n -> preparing(n, NOW)).toList();

        service.reconcile();
        assertThat(expired).filteredOn(s -> !s.isValid()).hasSize(100);

        service.reconcile();
        assertThat(expired).noneMatch(StreamSession::isValid);
    }

    // ---- 신호 보정 (ST-T022, ST-D040 (1)) ----

    @Test
    void publishingConnectingSessionIsConfirmedLikeStartSignal() {
        StreamSession session = session(1, StreamSessionStatus.CONNECTING);

        service.reconcile();

        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(broadcasts.calls).containsExactly("confirm:1");
    }

    /** 연결은 성립했지만 아직 경로의 송출자가 아닌 세션(ST-D044). */
    @ParameterizedTest
    @EnumSource(value = PublishSessionState.class, names = {"UNKNOWN", "UNAVAILABLE"})
    void connectingSessionThatIsNotThePathPublisherIsNotConfirmed(PublishSessionState state) {
        StreamSession session = session(1, StreamSessionStatus.CONNECTING);
        media.publisher = id -> state;

        service.reconcile();

        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(broadcasts.calls).isEmpty();
    }

    @Test
    void pathLookupOutageStopsTheStep() {
        IntStream.rangeClosed(1, 5).forEach(n -> session(n, StreamSessionStatus.CONNECTING));
        media.publisher = id -> PublishSessionState.UNAVAILABLE;

        service.reconcile();

        assertThat(media.looked).hasSize(3);
    }

    @Test
    void onlyConnectingSessionsNeedThePathPublisher() {
        session(1, StreamSessionStatus.ACTIVE);
        session(2, StreamSessionStatus.STOPPING);
        media.publisher = id -> {
            throw new AssertionError("CONNECTING이 아닌 세션의 경로를 조회함");
        };

        service.reconcile();
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,FAILED", "ACTIVE,CLOSED", "STOPPING,CLOSED"})
    void absentSessionEndsLikeDisconnectSignal(StreamSessionStatus before, StreamSessionStatus after) {
        StreamSession session = session(1, before);
        media.lookup = id -> PublishSessionState.ABSENT;

        service.reconcile();

        assertThat(session.getStatus()).isEqualTo(after);
        assertThat(broadcasts.calls).containsExactly("interrupt:1");
    }

    @ParameterizedTest
    @EnumSource(value = PublishSessionState.class, names = {"UNKNOWN", "UNAVAILABLE"})
    void undecidableSessionIsLeftAlone(PublishSessionState state) {
        StreamSession session = session(1, StreamSessionStatus.CONNECTING);
        media.lookup = id -> state;

        service.reconcile();

        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(broadcasts.calls).isEmpty();
    }

    @Test
    void activePublishingSessionAndPreparingAreLeftAlone() {
        session(1, StreamSessionStatus.ACTIVE);
        preparing(2, NOW.plusSeconds(1));

        service.reconcile();

        assertThat(broadcasts.calls).isEmpty();
        assertThat(media.looked).containsExactly(connection(1));
    }

    @Test
    void publishingConnectingSessionOfEndedBroadcastIsRefusedAndKicked() {
        StreamSession session = session(1, StreamSessionStatus.CONNECTING);
        broadcasts.states.put(1L, BroadcastState.ENDED);
        broadcasts.confirm = BroadcastTransitionResult.REJECTED;

        service.reconcile();

        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(media.kicked).containsExactly(connection(1));
    }

    @Test
    void outageOfOneLookupDoesNotStopOthers() {
        StreamSession unreadable = session(1, StreamSessionStatus.ACTIVE);
        StreamSession gone = session(2, StreamSessionStatus.ACTIVE);
        media.lookup = id -> id.equals(connection(1)) ? PublishSessionState.UNAVAILABLE : PublishSessionState.ABSENT;

        service.reconcile();

        assertThat(unreadable.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(gone.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,PUBLISHING", "CONNECTING,ABSENT", "ACTIVE,ABSENT"})
    void sessionsSharingAConnectionAreNotCorrected(StreamSessionStatus status, PublishSessionState state,
                                                   CapturedOutput output) {
        StreamSession first = session(1, status);
        StreamSession second = sessions.add(2, 2L, status, first.getConnectionId());
        media.lookup = id -> state;
        publishing(first);

        service.reconcile();

        assertThat(List.of(first, second)).extracting(StreamSession::getStatus).containsExactly(status, status);
        assertThat(broadcasts.calls).isEmpty();
        assertThat(media.kicked).isEmpty();
        assertThat(output).contains("연결 식별자 중복");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void kickOutageOfRefusedPublishersStopsTheStep(boolean exception) {
        IntStream.rangeClosed(1, 5).forEach(n -> session(n, StreamSessionStatus.CONNECTING));
        broadcasts.confirm = BroadcastTransitionResult.REJECTED;
        media.kick = MediaKickResult.RETRYABLE;
        media.kickError = exception ? new IllegalStateException("boom") : null;

        service.reconcile();
        assertThat(media.kicked).containsExactlyElementsOf(connections(1, 3));

        service.reconcile();
        assertThat(media.kicked).containsExactlyElementsOf(connections(1, 5));
    }

    @ParameterizedTest
    @EnumSource(value = MediaKickResult.class, names = "RETRYABLE", mode = EnumSource.Mode.EXCLUDE)
    void kickResultThatIsNotAnOutageDoesNotStopTheStep(MediaKickResult result) {
        IntStream.rangeClosed(1, 5).forEach(n -> session(n, StreamSessionStatus.CONNECTING));
        broadcasts.confirm = BroadcastTransitionResult.REJECTED;
        media.kick = result;

        service.reconcile();

        assertThat(media.kicked).containsExactlyElementsOf(connections(1, 5));
    }

    // ---- 공정성 (ST-T047, ST-D039 (2)) ----

    @ParameterizedTest
    @EnumSource(value = PublishSessionState.class, names = {"PUBLISHING", "UNKNOWN"})
    void everySessionIsVisitedAcrossCyclesAndThenAgainFromTheStart(PublishSessionState state) {
        IntStream.rangeClosed(1, 150).forEach(n -> session(n, StreamSessionStatus.ACTIVE));
        media.lookup = id -> state;

        service.reconcile();
        assertThat(media.looked).containsExactlyElementsOf(connections(1, 100));
        service.reconcile();
        assertThat(media.looked).hasSize(150).containsAll(connections(101, 150));
        service.reconcile();
        assertThat(media.looked.subList(150, 250)).containsExactlyElementsOf(connections(1, 100));
    }

    @Test
    void outageStopsTheStageAfterThreeInARowAndNextCycleContinuesAfterThem() {
        IntStream.rangeClosed(1, 8).forEach(n -> session(n, StreamSessionStatus.ACTIVE));
        media.lookup = id -> PublishSessionState.UNAVAILABLE;

        service.reconcile();
        assertThat(media.looked).containsExactlyElementsOf(connections(1, 3));
        service.reconcile();
        assertThat(media.looked.subList(3, 6)).containsExactlyElementsOf(connections(4, 6));
        service.reconcile();
        service.reconcile();
        assertThat(media.looked.subList(6, 11)).containsExactlyElementsOf(List.of(
                connection(7), connection(8), connection(1), connection(2), connection(3)));
    }

    @Test
    void failingTargetsAreIsolatedFromEachOther() {
        StreamSession failing = session(1, StreamSessionStatus.ACTIVE);
        StreamSession gone = session(2, StreamSessionStatus.ACTIVE);
        media.lookup = id -> PublishSessionState.ABSENT;
        sessions.failingFindById.add(failing.getId());

        service.reconcile();

        assertThat(failing.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(gone.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
    }

    @Test
    void failedStageDoesNotStopOtherStages() {
        sessions.failConnectedQuery = true;
        StreamSession expired = preparing(1, NOW);
        live(2, sessionId(2));
        publishing(media.unknown(9));

        service.reconcile();

        assertThat(expired.getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(broadcasts.calls).containsExactly("interrupt:2");
        assertThat(media.kicked).containsExactly(connection(9));
    }

    // ---- 끝난 세션으로 남은 LIVE (ST-T048, ST-D040 (2)) ----

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"CLOSED", "FAILED"})
    void liveBroadcastOfEndedSessionIsInterrupted(StreamSessionStatus status) {
        live(1, session(1, status).getId());

        service.reconcile();

        assertThat(broadcasts.calls).containsExactly("interrupt:1");
    }

    @Test
    void liveBroadcastOfMissingSessionIsInterrupted() {
        live(1, sessionId(1));

        service.reconcile();

        assertThat(broadcasts.calls).containsExactly("interrupt:1");
    }

    /** 조회 실패는 "세션 없음"이 아니다. */
    @Test
    void liveBroadcastIsNotInterruptedWhenItsSessionCannotBeRead() {
        live(1, session(1, StreamSessionStatus.CLOSED).getId());
        live(2, session(2, StreamSessionStatus.CLOSED).getId());
        sessions.failingFindById.add(sessionId(1));

        service.reconcile();

        assertThat(broadcasts.calls).containsExactly("interrupt:2");
    }

    @Test
    void liveBroadcastOfValidSessionIsLeftAlone() {
        live(1, session(1, StreamSessionStatus.ACTIVE).getId());

        service.reconcile();

        assertThat(broadcasts.calls).isEmpty();
    }

    @Test
    void refusedInterruptIsCalledAgainNextCycle() {
        live(1, sessionId(1));
        broadcasts.interrupt = BroadcastTransitionResult.CONFLICT;

        service.reconcile();
        service.reconcile();

        assertThat(broadcasts.calls).containsExactly("interrupt:1", "interrupt:1");
    }

    @Test
    void liveBroadcastsAreReadInBatches() {
        IntStream.rangeClosed(1, 150).forEach(n -> live(n, sessionId(n)));

        service.reconcile();
        assertThat(broadcasts.calls).hasSize(100).startsWith("interrupt:1").endsWith("interrupt:100");
        service.reconcile();
        assertThat(broadcasts.calls).hasSize(150).endsWith("interrupt:150");
        service.reconcile();
        assertThat(broadcasts.calls.get(150)).isEqualTo("interrupt:1");
    }

    // ---- 남은 송출 차단 (ST-T024, ST-D041) ----

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = {"CLOSED", "FAILED"})
    void publishingEndedSessionIsKicked(StreamSessionStatus status) {
        publishing(session(1, status));

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(1));
    }

    @Test
    void publishingConnectionMissingFromDatabaseIsKicked() {
        publishing(media.unknown(1));

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(1));
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,ENDED", "CONNECTING,", "ACTIVE,ENDED", "ACTIVE,", "STOPPING,ENDED", "STOPPING,LIVE"})
    void publishingSessionOfFinishedBroadcastIsKickedAndClosed(StreamSessionStatus status, BroadcastState state) {
        StreamSession session = session(1, status);
        media.lookup = id -> PublishSessionState.UNKNOWN; // 신호 보정이 먼저 처리하지 않게 한다
        broadcasts.states.put(1L, state);
        publishing(session);

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(1));
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
    }

    @ParameterizedTest
    @CsvSource({"CONNECTING,READY", "CONNECTING,INTERRUPTED", "ACTIVE,LIVE", "ACTIVE,INTERRUPTED"})
    void normalPublisherIsNotKicked(StreamSessionStatus status, BroadcastState state) {
        media.lookup = id -> PublishSessionState.UNKNOWN;
        broadcasts.states.put(1L, state);
        publishing(session(1, status));

        service.reconcile();

        assertThat(media.kicked).isEmpty();
    }

    @Test
    void newPublisherOfTheSameBroadcastIsNotKickedWithTheOldOne() {
        StreamSession old = session(1, 7L, StreamSessionStatus.CLOSED);
        StreamSession current = session(2, 7L, StreamSessionStatus.ACTIVE);
        publishing(old, current);

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(1));
        assertThat(current.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    @Test
    void nothingIsKickedWithoutACompleteList() {
        session(1, StreamSessionStatus.CLOSED);
        media.listed = null;

        service.reconcile();

        assertThat(media.kicked).isEmpty();
    }

    @Test
    void connectionIsNotKickedWhenItCannotBeJudged() {
        StreamSession unreadable = session(1, StreamSessionStatus.CLOSED);
        sessions.failingConnections.add(unreadable.getConnectionId());
        StreamSession duplicated = session(2, StreamSessionStatus.CLOSED);
        sessions.add(3, 3L, StreamSessionStatus.CLOSED, duplicated.getConnectionId());
        StreamSession statusUnreadable = session(4, StreamSessionStatus.ACTIVE);
        broadcasts.failingStatus.add(4L);
        publishing(unreadable, duplicated, statusUnreadable);

        service.reconcile();

        assertThat(media.kicked).isEmpty();
    }

    @Test
    void duplicatedConnectionIsNotReportedAsRecoveredUntilItIsGone(CapturedOutput output) {
        StreamSession duplicated = session(1, StreamSessionStatus.CLOSED);
        sessions.add(2, 2L, StreamSessionStatus.CLOSED, duplicated.getConnectionId());
        publishing(duplicated);

        service.reconcile();
        assertThat(output).contains("연결 식별자 중복").doesNotContain("복구");

        media.listed.clear();
        service.reconcile();
        assertThat(output).containsOnlyOnce("복구");
    }

    @Test
    void duplicatedConnectionIsNotReportedAsRecoveredWhenItsLookupFails(CapturedOutput output) {
        StreamSession duplicated = duplicatedPublisher();
        service.reconcile();

        sessions.failingConnections.add(duplicated.getConnectionId());
        service.reconcile();

        assertThat(output).contains("연결 식별자 중복").doesNotContain("송출 세션 식별 복구");
    }

    /** 중복을 확인하다 실패해도 남은 송출 차단의 실패로 기록하지 않는다. */
    @Test
    void failedDuplicateCheckIsNotLoggedAsKickFailure(CapturedOutput output) {
        StreamSession first = session(1, StreamSessionStatus.CONNECTING);
        sessions.add(2, 2L, StreamSessionStatus.CONNECTING, first.getConnectionId());
        media.lookup = id -> PublishSessionState.ABSENT;
        service.reconcile();

        sessions.failingConnections.add(first.getConnectionId()); // 송출 목록에는 없어 차단 단계는 조회하지 않는다
        service.reconcile();

        assertThat(output).contains("송출 세션 식별 재확인 실패: cause=").doesNotContain("남은 송출 차단 실패");
    }

    /** 장애(3번 연속)와 처리량 상한(100건)으로 멈춘 경우. */
    @ParameterizedTest
    @EnumSource(value = MediaKickResult.class, names = {"RETRYABLE", "FAILED"})
    void duplicatedConnectionIsNotReportedAsRecoveredWhenTheStepStopsEarly(MediaKickResult kick, CapturedOutput output) {
        duplicatedPublisher();
        media.kick = kick;
        IntStream.rangeClosed(3, 152).forEach(n -> publishing(media.unknown(n)));

        IntStream.range(0, 6).forEach(i -> service.reconcile());

        assertThat(output).contains("연결 식별자 중복").doesNotContain("송출 세션 식별 복구");
    }

    @Test
    void duplicatedConnectionIsNotReportedAsRecoveredWhileItsSessionsAreStillUsed(CapturedOutput output) {
        StreamSession first = session(1, StreamSessionStatus.CONNECTING);
        sessions.add(2, 2L, StreamSessionStatus.CONNECTING, first.getConnectionId());
        media.lookup = id -> PublishSessionState.ABSENT; // 송출 목록에는 없다

        IntStream.range(0, 3).forEach(i -> service.reconcile());

        assertThat(output).contains("연결 식별자 중복").doesNotContain("송출 세션 식별 복구");
    }

    @Test
    void duplicatedConnectionIsReportedAsRecoveredWhenOnlyOneSessionIsLeft(CapturedOutput output) {
        StreamSession duplicated = duplicatedPublisher();
        service.reconcile();

        sessions.byId.remove(sessionId(2).toString());
        service.reconcile();

        assertThat(output).containsOnlyOnce("송출 세션 식별 복구");
        assertThat(media.kicked).containsExactly(UUID.fromString(duplicated.getConnectionId()));
    }

    /** 차단이 매 주기 상한에 닿아 끝까지 돌지 못해도, 목록을 읽은 주기에는 중복을 다시 확인한다. */
    @Test
    void duplicatedConnectionIsRecoveredEvenWhenKicksHitTheLimitEveryCycle(CapturedOutput output) {
        duplicatedPublisher();
        media.kick = MediaKickResult.FAILED;
        IntStream.rangeClosed(3, 152).forEach(n -> publishing(media.unknown(n)));
        service.reconcile();

        sessions.byId.remove(sessionId(2).toString());
        IntStream.range(0, 2).forEach(i -> service.reconcile());

        assertThat(output).containsOnlyOnce("송출 세션 식별 복구");
    }

    /** 중복 재확인도 대상마다 실패를 격리하고, 연속 3번이면 멈췄다가 다음 주기에 그다음 연결부터 이어 간다. */
    @Test
    void duplicateChecksIsolateFailuresAndContinueFromTheNextConnection(CapturedOutput output) {
        IntStream.rangeClosed(1, 4).forEach(n -> {
            StreamSession first = session(n, StreamSessionStatus.CLOSED);
            sessions.add(10 + n, 10L + n, StreamSessionStatus.CLOSED, first.getConnectionId());
            publishing(first);
        });
        service.reconcile();
        media.listed.clear();
        IntStream.rangeClosed(1, 4).forEach(n -> sessions.failingConnections.add(connection(n).toString()));

        sessions.connectionLookups.clear();
        service.reconcile();
        assertThat(sessions.connectionLookups).containsExactlyElementsOf(names(1, 2, 3));

        sessions.connectionLookups.clear();
        service.reconcile();
        assertThat(sessions.connectionLookups).containsExactlyElementsOf(names(4, 1, 2));

        sessions.failingConnections.remove(connection(4).toString()); // 실패한 연결은 남고 풀린 연결만 지운다
        IntStream.rangeClosed(2, 4).forEach(n -> sessions.byId.remove(sessionId(10 + n).toString()));
        service.reconcile();
        assertThat(output).doesNotContain("송출 세션 식별 복구");

        sessions.failingConnections.clear();
        sessions.byId.remove(sessionId(11).toString());
        service.reconcile();
        assertThat(output).containsOnlyOnce("송출 세션 식별 복구");
    }

    private static List<String> names(int... n) {
        return Arrays.stream(n).mapToObj(i -> connection(i).toString()).toList();
    }

    /** 송출 목록을 읽지 못한 주기에는 중복이 풀렸는지 판단하지 않는다. */
    @Test
    void duplicatedConnectionIsNotCheckedWithoutACompleteList(CapturedOutput output) {
        duplicatedPublisher();
        service.reconcile();

        sessions.byId.remove(sessionId(2).toString());
        media.listed = null;
        sessions.connectionLookups.clear();
        service.reconcile();

        assertThat(sessions.connectionLookups).isEmpty();
        assertThat(output).doesNotContain("송출 세션 식별 복구");
    }

    /** 끝난 세션 둘이 같은 연결 식별자를 가진 송출. */
    private StreamSession duplicatedPublisher() {
        StreamSession duplicated = session(1, StreamSessionStatus.CLOSED);
        sessions.add(2, 2L, StreamSessionStatus.CLOSED, duplicated.getConnectionId());
        publishing(duplicated);
        return duplicated;
    }

    @Test
    void sessionStaysStoppingWhenKickFails() {
        StreamSession session = session(1, StreamSessionStatus.ACTIVE);
        broadcasts.states.put(1L, BroadcastState.ENDED);
        media.kick = MediaKickResult.FAILED;
        publishing(session);

        service.reconcile();

        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.STOPPING);
    }

    @Test
    void kicksAreLimitedPerCycleAndContinueFromTheNextConnection() {
        media.kick = MediaKickResult.FAILED; // 모두 실패해도 위치는 나아간다
        IntStream.rangeClosed(1, 150).forEach(n -> publishing(media.unknown(n)));

        service.reconcile();
        assertThat(media.kicked).containsExactlyElementsOf(connections(1, 100));
        service.reconcile();
        assertThat(media.kicked.subList(100, 150)).containsExactlyElementsOf(connections(101, 150));
        assertThat(media.kicked.subList(150, 200)).containsExactlyElementsOf(connections(1, 50));
    }

    /** 정상 송출을 확인하는 조회는 kick 상한에 들지 않는다. */
    @Test
    void normalPublishersDoNotUseUpTheKickLimit() {
        IntStream.rangeClosed(1, 150).forEach(n -> publishing(session(n, StreamSessionStatus.ACTIVE)));
        publishing(media.unknown(200));

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(200));
    }

    /** {@code /stop}과 달리 같은 주기에 다시 시도하지 않는다. 다음 주기가 다시 한다. */
    @Test
    void failedKickIsNotRetriedInTheSameCycle() {
        media.kick = MediaKickResult.RETRYABLE;
        publishing(session(1, StreamSessionStatus.CLOSED), media.unknown(2));

        service.reconcile();
        assertThat(media.kicked).containsExactly(connection(1), connection(2));

        service.reconcile();
        assertThat(media.kicked).hasSize(4);
    }

    @Test
    void kickOutageStopsAfterThreeInARowAndContinuesNextCycle() {
        media.kick = MediaKickResult.RETRYABLE;
        IntStream.rangeClosed(1, 5).forEach(n -> publishing(media.unknown(n)));

        service.reconcile();
        assertThat(media.kicked).containsExactlyElementsOf(connections(1, 3));
        service.reconcile();
        assertThat(media.kicked.subList(3, 6)).containsExactly(connection(4), connection(5), connection(1));
    }

    // ---- 회원 비ACTIVE 송출 차단 (ST-T053, ST-D050) ----

    @ParameterizedTest
    @CsvSource({"ACTIVE,CLOSED", "CONNECTING,FAILED"})
    void inactiveMembersPublisherIsKickedAndEndedLikeDisconnect(StreamSessionStatus before, StreamSessionStatus after) {
        StreamSession session = session(1, before);
        media.lookup = id -> PublishSessionState.UNKNOWN; // 신호 보정이 먼저 처리하지 않게 한다
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        publishing(session);

        service.reconcile();

        assertThat(broadcasts.allowanceChecks).containsExactly("1:" + OWNER);
        assertThat(media.kicked).containsExactly(connection(1));
        assertThat(session.getStatus()).isEqualTo(after);
        assertThat(broadcasts.calls).containsExactly("interrupt:1");
    }

    @ParameterizedTest
    @EnumSource(value = PublishAllowance.class, names = "MEMBER_INACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void publisherIsNotKickedForOtherAllowanceResults(PublishAllowance allowance) {
        StreamSession session = session(1, StreamSessionStatus.ACTIVE);
        broadcasts.allowance = id -> allowance;
        publishing(session);

        service.reconcile();

        assertThat(media.kicked).isEmpty();
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(broadcasts.calls).isEmpty();
    }

    /** 종료를 확인하지 못하면 끊김으로 처리하지 않고 다음 주기에 다시 끊는다. */
    @ParameterizedTest
    @EnumSource(value = MediaKickResult.class, names = {"RETRYABLE", "FAILED"})
    void unconfirmedKickChangesNothingAndIsRetriedNextCycle(MediaKickResult result) {
        StreamSession session = session(1, StreamSessionStatus.ACTIVE);
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        media.kick = result;
        publishing(session);

        service.reconcile();
        assertThat(media.kicked).containsExactly(connection(1));
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(broadcasts.calls).isEmpty();

        media.kick = MediaKickResult.STOPPED;
        service.reconcile();
        assertThat(media.kicked).containsExactly(connection(1), connection(1));
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(broadcasts.calls).containsExactly("interrupt:1");
    }

    /** 끊김 처리의 중단 전이가 경쟁으로 실패해도 세션은 끝났으므로, 다음 주기의 남은 LIVE 처리가 다시 중단한다(ST-D040 (2)). */
    @Test
    void interruptRefusedAfterInactiveKickIsRetriedByLeftLiveStepNextCycle() {
        StreamSession session = session(1, StreamSessionStatus.ACTIVE);
        live(1, session.getId());
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        broadcasts.interrupt = BroadcastTransitionResult.CONFLICT;
        publishing(session);

        service.reconcile();
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(broadcasts.calls).containsExactly("interrupt:1");

        broadcasts.interrupt = BroadcastTransitionResult.CHANGED;
        media.listed.clear(); // 끊긴 연결은 목록에 없다
        service.reconcile();
        assertThat(broadcasts.calls).containsExactly("interrupt:1", "interrupt:1");
    }

    @Test
    void kickErrorChangesNothing() {
        StreamSession session = session(1, StreamSessionStatus.ACTIVE);
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        media.kickError = new IllegalStateException("boom");
        publishing(session);

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(1));
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(broadcasts.calls).isEmpty();
    }

    @Test
    void allowanceLookupFailureOfOnePublisherDoesNotStopOthers() {
        StreamSession unreadable = session(1, StreamSessionStatus.ACTIVE);
        StreamSession inactive = session(2, StreamSessionStatus.ACTIVE);
        broadcasts.failingAllowance.add(1L);
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        publishing(unreadable, inactive);

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(2));
        assertThat(unreadable.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(inactive.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
    }

    @Test
    void allowanceLookupOutageStopsTheStepAfterThreeInARowAndContinuesNextCycle() {
        IntStream.rangeClosed(1, 5).forEach(n -> publishing(session(n, StreamSessionStatus.ACTIVE)));
        broadcasts.failingAllowance.addAll(List.of(1L, 2L, 3L, 4L, 5L));

        service.reconcile();
        assertThat(broadcasts.allowanceChecks).hasSize(3);
        assertThat(media.kicked).isEmpty();

        broadcasts.failingAllowance.clear();
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        service.reconcile();
        assertThat(media.kicked).containsExactly(connection(4), connection(5), connection(1), connection(2),
                connection(3));
    }

    @Test
    void inactivePublisherKicksShareTheLimitPerCycle() {
        IntStream.rangeClosed(1, 150).forEach(n -> publishing(session(n, StreamSessionStatus.ACTIVE)));
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        media.kick = MediaKickResult.FAILED; // 상태가 그대로라 다음 주기에도 대상이다

        service.reconcile();
        assertThat(media.kicked).containsExactlyElementsOf(connections(1, 100));
        service.reconcile();
        assertThat(media.kicked.subList(100, 150)).containsExactlyElementsOf(connections(101, 150));
    }

    /** 송출 허용을 조회하는 동안 옛 세션이 끝나고 새 세션이 송출을 시작해도 새 세션은 건드리지 않는다. */
    @Test
    void newSessionStartedWhileTheOldOneIsJudgedIsNotTouched() {
        StreamSession old = session(1, 7L, StreamSessionStatus.ACTIVE);
        publishing(old);
        List<StreamSession> replaced = new ArrayList<>();
        broadcasts.allowance = id -> {
            old.close(NOW); // 끊김 신호가 먼저 처리됐다
            replaced.add(session(2, 7L, StreamSessionStatus.ACTIVE)); // 재연결한 새 세션
            return PublishAllowance.MEMBER_INACTIVE;
        };

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(1));
        assertThat(replaced).singleElement().extracting(StreamSession::getStatus).isEqualTo(StreamSessionStatus.ACTIVE);
    }

    @Test
    void inactivePublisherKickIsLoggedWithoutIdentifiers(CapturedOutput output) {
        StreamSession session = session(1, StreamSessionStatus.ACTIVE);
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        publishing(session);

        service.reconcile();

        assertThat(output.getAll().lines().filter(line -> line.contains("회원 비활성 송출 차단")))
                .singleElement().asString().contains("INFO");
        assertThat(output.getAll()).doesNotContain(session.getId().toString())
                .doesNotContain(session.getConnectionId()).doesNotContain(session.getCredentialHash());
    }

    @Test
    void unconfirmedKickIsNotLoggedAsBlocked(CapturedOutput output) {
        broadcasts.allowance = id -> PublishAllowance.MEMBER_INACTIVE;
        media.kick = MediaKickResult.FAILED;
        publishing(session(1, StreamSessionStatus.ACTIVE));

        service.reconcile();

        assertThat(media.kicked).containsExactly(connection(1));
        assertThat(output.getAll()).doesNotContain("회원 비활성 송출 차단");
    }

    // ---- 로그 (ST-T047, ST-D039 (5)) ----

    @Test
    void repeatedFailureIsLoggedOnceAndRecoveryOnce(CapturedOutput output) {
        sessions.failConnectedQuery = true;
        IntStream.range(0, 5).forEach(i -> service.reconcile());
        sessions.failConnectedQuery = false;
        IntStream.range(0, 5).forEach(i -> service.reconcile());

        assertThat(output.getAll().lines().filter(line -> line.contains("송출 신호 보정 실패"))).hasSize(1);
        assertThat(output.getAll().lines().filter(line -> line.contains("송출 신호 보정 복구"))).hasSize(1);
    }

    @Test
    void failureLogHasNoIdentifiers(CapturedOutput output) {
        StreamSession session = session(1, StreamSessionStatus.CLOSED);
        sessions.failingFindById.add(session.getId());
        sessions.failingConnections.add(session.getConnectionId());
        live(1, session.getId());
        publishing(session);

        service.reconcile();

        assertThat(output.getAll()).contains("실패").doesNotContain(session.getId().toString())
                .doesNotContain(session.getConnectionId()).doesNotContain(session.getCredentialHash());
    }

    // ---- 대역 ----

    private static UUID sessionId(int n) {
        return new UUID(0x4000L, 0x8000000000000000L + n);
    }

    private static UUID connection(int n) {
        return new UUID(0x1_0000_4000L, 0x8000000000000000L + n);
    }

    private static List<UUID> connections(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(StreamReconciliationServiceTest::connection).toList();
    }

    private StreamSession preparing(int n, Instant expiresAt) {
        StreamSession session = StreamSession.prepare(sessionId(n), n, OWNER, String.format("%064x", n), expiresAt);
        sessions.byId.put(session.getId().toString(), session);
        return session;
    }

    /** n번 방송의 n번 세션. 정상 방송 상태는 LIVE다. */
    private StreamSession session(int n, StreamSessionStatus status) {
        return session(n, n, status);
    }

    private StreamSession session(int n, long broadcastId, StreamSessionStatus status) {
        return sessions.add(n, broadcastId, status, connection(n).toString());
    }

    private void live(int n, UUID sessionId) {
        broadcasts.live.add(new LiveBroadcast(n, sessionId));
    }

    private void publishing(StreamSession... listed) {
        for (StreamSession session : listed) {
            publishing(UUID.fromString(session.getConnectionId()));
        }
    }

    private void publishing(StreamSession session, UUID connection) {
        publishing(session);
        publishing(connection);
    }

    private void publishing(UUID connection) {
        media.listed.add(0, connection); // 목록 순서에 기대지 않게 뒤집는다
    }

    private static final class Media implements MediaSessionReader, MediaSessionKicker {
        Function<UUID, PublishSessionState> lookup = id -> PublishSessionState.PUBLISHING;
        Function<UUID, PublishSessionState> publisher = id -> PublishSessionState.PUBLISHING;
        MediaKickResult kick = MediaKickResult.STOPPED;
        RuntimeException kickError;
        List<UUID> listed = new ArrayList<>();
        final List<UUID> looked = new ArrayList<>();
        final List<UUID> kicked = new ArrayList<>();

        UUID unknown(int n) {
            return connection(n);
        }

        @Override
        public PublishSessionState findPublishSession(UUID connectionId) {
            looked.add(connectionId);
            return lookup.apply(connectionId);
        }

        @Override
        public PublishSessionState findPathPublisher(String streamPathId, UUID connectionId) {
            assertThat(streamPathId).isEqualTo("a".repeat(32));
            return publisher.apply(connectionId);
        }

        @Override
        public Optional<List<UUID>> findPublishingConnections() {
            return Optional.ofNullable(listed);
        }

        @Override
        public MediaKickResult kick(UUID connectionId) {
            kicked.add(connectionId);
            if (kickError != null) {
                throw kickError;
            }
            return kick;
        }
    }

    private static final class Broadcasts implements BroadcastQueryApi, BroadcastTransitionApi {
        final List<String> calls = new ArrayList<>();
        /** 값이 null이면 없는(삭제된) 방송, 키가 없으면 LIVE. */
        final Map<Long, BroadcastState> states = new HashMap<>();
        final Set<Long> failingStatus = new HashSet<>();
        final List<LiveBroadcast> live = new ArrayList<>();
        BroadcastTransitionResult confirm = BroadcastTransitionResult.CHANGED;
        BroadcastTransitionResult interrupt = BroadcastTransitionResult.CHANGED;
        /** 송출 허용 조회 결과(방송 ID별). 기본은 허용이다. */
        Function<Long, PublishAllowance> allowance = id -> PublishAllowance.ALLOWED;
        final Set<Long> failingAllowance = new HashSet<>();
        /** "방송 ID:회원 ID". */
        final List<String> allowanceChecks = new ArrayList<>();

        @Override
        public Optional<BroadcastStatusView> findStatus(long broadcastId) {
            if (failingStatus.contains(broadcastId)) {
                throw new DataAccessResourceFailureException("down");
            }
            BroadcastState state = states.getOrDefault(broadcastId, BroadcastState.LIVE);
            return Optional.ofNullable(state).map(s -> new BroadcastStatusView(broadcastId, OWNER, s, null, "a".repeat(32)));
        }

        @Override
        public List<LiveBroadcast> findLiveBroadcasts(long after, int limit) {
            return live.stream().filter(b -> b.broadcastId() > after)
                    .sorted(Comparator.comparing(LiveBroadcast::broadcastId)).limit(limit).toList();
        }

        @Override
        public BroadcastTransitionResult confirmPublish(long broadcastId, long memberId, UUID streamSessionId) {
            calls.add("confirm:" + broadcastId);
            return confirm;
        }

        @Override
        public BroadcastTransitionResult interrupt(long broadcastId, UUID streamSessionId) {
            calls.add("interrupt:" + broadcastId);
            return interrupt;
        }

        @Override
        public BroadcastTransitionResult end(long broadcastId, long memberId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PublishAllowance checkPublishAllowance(long broadcastId, long memberId) {
            allowanceChecks.add(broadcastId + ":" + memberId);
            if (failingAllowance.contains(broadcastId)) {
                throw new DataAccessResourceFailureException("down");
            }
            return allowance.apply(broadcastId);
        }
    }

    private static final class Sessions implements StreamSessionRepository {
        final Map<String, StreamSession> byId = new TreeMap<>(); // PostgreSQL uuid와 같은 순서
        final Set<UUID> failingFindById = new HashSet<>();
        final Set<String> failingConnections = new HashSet<>();
        final List<String> connectionLookups = new ArrayList<>();
        boolean failConnectedQuery;

        StreamSession add(int n, long broadcastId, StreamSessionStatus status, String connectionId) {
            StreamSession session = StreamSession.prepare(sessionId(n), broadcastId, OWNER, String.format("%064x", n),
                    NOW.plusSeconds(300));
            session.markConnecting(connectionId);
            switch (status) {
                case CONNECTING -> { }
                case FAILED -> session.fail(NOW);
                case ACTIVE -> session.markActive(NOW);
                case STOPPING -> {
                    session.markActive(NOW);
                    session.requestStop();
                }
                case CLOSED -> session.close(NOW);
                case PREPARING -> throw new IllegalArgumentException();
            }
            byId.put(session.getId().toString(), session);
            return session;
        }

        private List<StreamSession> after(UUID after, int limit, java.util.function.Predicate<StreamSession> filter) {
            return byId.entrySet().stream().filter(e -> e.getKey().compareTo(after.toString()) > 0)
                    .map(Map.Entry::getValue).filter(filter).limit(limit).toList();
        }

        @Override
        public List<StreamSession> findConnectedAfter(UUID after, int limit) {
            if (failConnectedQuery) {
                throw new DataAccessResourceFailureException("down");
            }
            return after(after, limit, s -> s.isValid() && s.getStatus() != StreamSessionStatus.PREPARING);
        }

        @Override
        public List<StreamSession> findExpiredPreparingAfter(Instant now, UUID after, int limit) {
            return after(after, limit, s -> s.getStatus() == StreamSessionStatus.PREPARING && s.isCredentialExpired(now));
        }

        @Override
        public Optional<StreamSession> findById(UUID id) {
            if (failingFindById.contains(id)) {
                throw new DataAccessResourceFailureException("down " + id);
            }
            return Optional.ofNullable(byId.get(id.toString()));
        }

        @Override
        public List<StreamSession> findByConnectionId(String connectionId) {
            connectionLookups.add(connectionId);
            if (failingConnections.contains(connectionId)) {
                throw new DataAccessResourceFailureException("down " + connectionId);
            }
            return byId.values().stream().filter(s -> connectionId.equals(s.getConnectionId())).toList();
        }

        @Override
        public StreamSession saveAndFlush(StreamSession session) {
            return session;
        }

        @Override
        public StreamSession save(StreamSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<StreamSession> findByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findByCredentialHash(String credentialHash) {
            throw new UnsupportedOperationException();
        }
    }
}
