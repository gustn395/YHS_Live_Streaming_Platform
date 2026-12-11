package com.yhs.livestreaming.broadcast.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.app.api.LiveBroadcast;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * BC-T060·T063·T064(BC-W08), BC-T018~T021(BC-W09 재연결·종료): 생명주기 서비스의 판정 순서·결과 대응·시스템 예외 전파·송출 허용 마감 경계·상태 조회. 실제 트랜잭션·DB
 * 경쟁은 app 통합 테스트(BroadcastLifecycleIntegrationTest·BroadcastLifecycleConcurrencyIntegrationTest)가 맡는다.
 */
class BroadcastLifecycleServiceTest {

    private static final long ID = 7L;
    private static final long OWNER = 11L;
    private static final long OTHER = 12L;
    private static final Instant T0 = Instant.parse("2026-12-05T06:00:00Z");
    private static final String PATH = "a".repeat(32);

    private final FakeRepository repository = new FakeRepository();
    private final FakeMembers members = new FakeMembers();
    private final List<Object> published = new ArrayList<>();
    private Broadcast broadcast;

    @BeforeEach
    void setUp() {
        broadcast = Broadcast.create(OWNER, "방송", null, PATH);
        repository.stored = broadcast;
        members.active.add(OWNER);
    }

    // ---- 송출 확인 (BC-D054 (1)) ----

    @Test
    void confirmPublishStartsReadyBroadcastAndPublishesStartedEvent() {
        UUID session = UUID.randomUUID();

        BroadcastTransitionResult result = service(T0).confirmPublish(ID, OWNER, session);

        assertThat(result).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.LIVE);
        assertThat(broadcast.getActiveStreamSessionId()).isEqualTo(session);
        assertThat(broadcast.getStartedAt()).isEqualTo(T0);
        assertThat(published).singleElement().isInstanceOfSatisfying(BroadcastStartedEvent.class, event -> {
            assertThat(event.eventId()).isNotNull();
            assertThat(event.broadcastId()).isEqualTo(ID);
            assertThat(event.ownerId()).isEqualTo(OWNER);
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(T0);
        });
    }

    @Test
    void confirmPublishMapsDomainNoChangeOutcomesWithoutEvents() {
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);

        assertThat(service(T0).confirmPublish(ID, OWNER, session)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
        assertThat(service(T0).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.REJECTED);

        broadcast.interrupt(session, T0.plusSeconds(1));
        // 중단된 같은 세션의 송출 확인도 멱등 성공이 아니라 전이 거부(BC-D054 (1), BC-T062 최신 상태 판정).
        assertThat(service(T0.plusSeconds(2)).confirmPublish(ID, OWNER, session))
                .isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);

        broadcast.end(T0.plusSeconds(3));
        assertThat(service(T0.plusSeconds(4)).confirmPublish(ID, OWNER, session))
                .isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(published).isEmpty();
    }

    @Test
    void confirmPublishChecksExistenceThenOwnerThenMemberBeforeState() {
        repository.stored = null;
        assertThat(service(T0).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.NOT_FOUND);

        repository.stored = broadcast;
        members.active.add(OTHER);
        assertThat(service(T0).confirmPublish(ID, OTHER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.NOT_OWNER);
        assertThat(members.calls.get()).isZero(); // 타인 요청에는 회원 조회 전에 끝난다.

        members.active.remove(OWNER);
        assertThat(service(T0).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.MEMBER_INACTIVE);

        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.READY);
        assertThat(published).isEmpty();
    }

    @Test
    void confirmPublishOnDeletedBroadcastIsNotFound() {
        broadcast.softDelete(T0);

        assertThat(service(T0).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.NOT_FOUND);
        assertThat(published).isEmpty();
    }

    @Test
    void memberLookupFailurePropagatesInsteadOfBecomingABusinessResult() {
        members.failure = new IllegalStateException("member store unavailable");

        assertThatThrownBy(() -> service(T0).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isSameAs(members.failure);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.READY);
        assertThat(published).isEmpty();
    }

    // ---- 비정상 중단 (BC-D054 (2)) ----

    @Test
    void interruptMovesCurrentLiveSessionToInterruptedWithDeadline() {
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        Instant at = T0.plusSeconds(30);

        assertThat(service(at).interrupt(ID, session)).isEqualTo(BroadcastTransitionResult.CHANGED);

        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(broadcast.getInterruptedAt()).isEqualTo(at);
        assertThat(broadcast.getReconnectDeadlineAt()).isEqualTo(at.plusSeconds(180));
        assertThat(published).singleElement().isInstanceOfSatisfying(BroadcastInterruptedEvent.class, event -> {
            assertThat(event.broadcastId()).isEqualTo(ID);
            assertThat(event.ownerId()).isEqualTo(OWNER);
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(at);
        });
    }

    @Test
    void interruptMapsStaleRepeatedAndReadyWithoutEventsOrMemberLookup() {
        assertThat(service(T0).interrupt(ID, UUID.randomUUID())).isEqualTo(BroadcastTransitionResult.REJECTED);

        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        assertThat(service(T0.plusSeconds(1)).interrupt(ID, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.STALE_IGNORED);

        broadcast.interrupt(session, T0.plusSeconds(2));
        assertThat(service(T0.plusSeconds(3)).interrupt(ID, session))
                .isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);

        broadcast.end(T0.plusSeconds(4));
        assertThat(service(T0.plusSeconds(5)).interrupt(ID, session))
                .isEqualTo(BroadcastTransitionResult.STALE_IGNORED);

        assertThat(published).isEmpty();
        assertThat(members.calls.get()).isZero(); // 중단 명령은 회원 상태를 보지 않는다.
    }

    @Test
    void interruptOnMissingBroadcastIsNotFound() {
        repository.stored = null;

        assertThat(service(T0).interrupt(ID, UUID.randomUUID())).isEqualTo(BroadcastTransitionResult.NOT_FOUND);
    }

    // ---- 재연결 (BC-D054 (1)·BC-D059·BC-D061) ----

    @Test
    void confirmPublishReconnectsInterruptedBroadcastWithUnusedSessionAndPublishesResumed() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        service(T0).confirmPublish(ID, OWNER, first);
        service(T0.plusSeconds(10)).interrupt(ID, first);
        published.clear();
        Instant now = T0.plusSeconds(20).plusNanos(1_500); // 판정·이벤트 모두 마이크로초로 자른 같은 값

        BroadcastTransitionResult result = service(now).confirmPublish(ID, OWNER, second);

        assertThat(result).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.LIVE);
        assertThat(broadcast.getActiveStreamSessionId()).isEqualTo(second);
        assertThat(broadcast.getReconnectDeadlineAt()).isNull();
        assertThat(broadcast.getInterruptedAt()).isEqualTo(T0.plusSeconds(10));
        assertThat(broadcast.hasUsedStreamSession(second)).isTrue();
        assertThat(published).singleElement().isInstanceOfSatisfying(BroadcastResumedEvent.class, event -> {
            assertThat(event.eventId()).isNotNull();
            assertThat(event.broadcastId()).isEqualTo(ID);
            assertThat(event.ownerId()).isEqualTo(OWNER);
            assertThat(event.streamSessionId()).isEqualTo(second);
            assertThat(event.occurredAt()).isEqualTo(T0.plusSeconds(20).plusNanos(1_000));
        });
    }

    @Test
    void confirmPublishRejectsReconnectWithPreviouslyUsedSession() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        service(T0).confirmPublish(ID, OWNER, first);
        service(T0.plusSeconds(10)).interrupt(ID, first);
        service(T0.plusSeconds(20)).confirmPublish(ID, OWNER, second);
        service(T0.plusSeconds(30)).interrupt(ID, second);
        published.clear();

        // A→B 재연결 뒤 B 중단 상태에서 A 재사용(BC-T018), 중단된 현재 세션 B(3차 리뷰 단언과 같은 규칙)
        assertThat(service(T0.plusSeconds(40)).confirmPublish(ID, OWNER, first))
                .isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(service(T0.plusSeconds(40)).confirmPublish(ID, OWNER, second))
                .isEqualTo(BroadcastTransitionResult.REJECTED);

        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(broadcast.getActiveStreamSessionId()).isEqualTo(second);
        assertThat(published).isEmpty();
    }

    @Test
    void reconnectIsAllowedJustBeforeDeadlineOnly() { // BC-T019
        UUID first = UUID.randomUUID();
        service(T0).confirmPublish(ID, OWNER, first);
        service(T0.plusSeconds(10)).interrupt(ID, first);
        Instant deadline = broadcast.getReconnectDeadlineAt();

        assertThat(service(deadline).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(service(deadline.minusNanos(1_000)).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.CHANGED);
    }

    // ---- 명시적 종료 (BC-D060·BC-D061) ----

    @Test
    void endFinishesLiveBroadcastAndPublishesEndedWithLastSessionWithoutMemberLookup() {
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        members.active.remove(OWNER); // 비활성 회원도 자기 방송은 끝낼 수 있다

        BroadcastTransitionResult result = service(T0.plusSeconds(30)).end(ID, OWNER);

        assertThat(result).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(broadcast.getEndedAt()).isEqualTo(T0.plusSeconds(30));
        assertThat(published).singleElement().isInstanceOfSatisfying(BroadcastEndedEvent.class, event -> {
            assertThat(event.eventId()).isNotNull();
            assertThat(event.broadcastId()).isEqualTo(ID);
            assertThat(event.ownerId()).isEqualTo(OWNER);
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(T0.plusSeconds(30));
        });
        assertThat(members.calls.get()).isZero();
    }

    @Test
    void endFinishesInterruptedBroadcast() {
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        broadcast.interrupt(session, T0.plusSeconds(10));

        assertThat(service(T0.plusSeconds(20)).end(ID, OWNER)).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(published).singleElement().isInstanceOf(BroadcastEndedEvent.class);
    }

    @Test
    void endMapsExistenceOwnerAndStateWithoutEvents() {
        repository.stored = null;
        assertThat(service(T0).end(ID, OWNER)).isEqualTo(BroadcastTransitionResult.NOT_FOUND);
        repository.stored = broadcast;

        assertThat(service(T0).end(ID, OWNER)).isEqualTo(BroadcastTransitionResult.REJECTED); // READY

        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        assertThat(service(T0.plusSeconds(1)).end(ID, OTHER)).isEqualTo(BroadcastTransitionResult.NOT_OWNER);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.LIVE);

        broadcast.end(T0.plusSeconds(2));
        assertThat(service(T0.plusSeconds(3)).end(ID, OWNER)).isEqualTo(BroadcastTransitionResult.ALREADY_APPLIED);
        assertThat(broadcast.getEndedAt()).isEqualTo(T0.plusSeconds(2));

        broadcast.softDelete(T0.plusSeconds(4));
        assertThat(service(T0.plusSeconds(5)).end(ID, OWNER)).isEqualTo(BroadcastTransitionResult.NOT_FOUND);
        assertThat(published).isEmpty();
        assertThat(members.calls.get()).isZero();
    }

    // ---- 트랜잭션 경계 (BC-D052·D053) ----

    @Test
    void optimisticLockFailureAtCommitBecomesConflict() {
        TransactionOperations failingCommit = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                action.doInTransaction(null);
                throw new ObjectOptimisticLockingFailureException(Broadcast.class, ID);
            }
        };

        assertThat(service(T0, failingCommit).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.CONFLICT);
    }

    @Test
    void otherCommitFailuresPropagate() {
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
        TransactionOperations failingCommit = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                throw failure;
            }
        };

        assertThatThrownBy(() -> service(T0, failingCommit).interrupt(ID, UUID.randomUUID())).isSameAs(failure);
    }

    // ---- 송출 허용 조회 (BC-D055) ----

    @Test
    void publishAllowanceChecksExistenceOwnerMemberThenState() {
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        members.active.add(OTHER);

        repository.stored = null;
        assertThat(service(T0).checkPublishAllowance(ID, OWNER)).isEqualTo(PublishAllowance.NOT_FOUND);
        repository.stored = broadcast;
        assertThat(service(T0).checkPublishAllowance(ID, OTHER)).isEqualTo(PublishAllowance.NOT_OWNER);
        members.active.remove(OWNER);
        assertThat(service(T0).checkPublishAllowance(ID, OWNER)).isEqualTo(PublishAllowance.MEMBER_INACTIVE);
        members.active.add(OWNER);
        assertThat(service(T0).checkPublishAllowance(ID, OWNER)).isEqualTo(PublishAllowance.ALREADY_LIVE);

        broadcast.end(T0.plusSeconds(1));
        assertThat(service(T0.plusSeconds(1)).checkPublishAllowance(ID, OWNER)).isEqualTo(PublishAllowance.ENDED);
        broadcast.softDelete(T0.plusSeconds(2));
        assertThat(service(T0.plusSeconds(2)).checkPublishAllowance(ID, OWNER)).isEqualTo(PublishAllowance.NOT_FOUND);
    }

    @Test
    void publishAllowanceAllowsReadyBroadcast() {
        assertThat(service(T0).checkPublishAllowance(ID, OWNER)).isEqualTo(PublishAllowance.ALLOWED);
    }

    @Test
    void publishAllowanceForInterruptedUsesDeadlineBoundary() {
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        broadcast.interrupt(session, T0.plusSeconds(10));
        Instant deadline = broadcast.getReconnectDeadlineAt();

        assertThat(service(deadline.minus(Duration.ofNanos(1_000))).checkPublishAllowance(ID, OWNER))
                .isEqualTo(PublishAllowance.ALLOWED);
        assertThat(service(deadline).checkPublishAllowance(ID, OWNER))
                .isEqualTo(PublishAllowance.RECONNECT_DEADLINE_PASSED);
        assertThat(service(deadline.plusSeconds(1)).checkPublishAllowance(ID, OWNER))
                .isEqualTo(PublishAllowance.RECONNECT_DEADLINE_PASSED);
    }

    @Test
    void allowedQueryDoesNotGuaranteeTransitionBecauseCommandRechecks() {
        assertThat(service(T0).checkPublishAllowance(ID, OWNER)).isEqualTo(PublishAllowance.ALLOWED);

        members.active.remove(OWNER); // 조회 뒤 회원이 비활성이 됨

        assertThat(service(T0).confirmPublish(ID, OWNER, UUID.randomUUID()))
                .isEqualTo(BroadcastTransitionResult.MEMBER_INACTIVE);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.READY);
    }

    // ---- 자동 종료 (BC-W10, BC-D062) ----

    @Test
    void expireIfDueEndsAtStoredDeadlineAndPublishesEndedOnce() { // BC-T023
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        broadcast.interrupt(session, T0.plusSeconds(10));
        Instant deadline = broadcast.getReconnectDeadlineAt();

        BroadcastTransitionResult result = service(deadline.plusSeconds(42)).expireIfDue(ID, deadline);

        assertThat(result).isEqualTo(BroadcastTransitionResult.CHANGED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        assertThat(broadcast.getEndedAt()).isEqualTo(deadline); // 처리 시각이 아니라 저장된 마감
        assertThat(published).singleElement().isInstanceOfSatisfying(BroadcastEndedEvent.class, event -> {
            assertThat(event.streamSessionId()).isEqualTo(session);
            assertThat(event.occurredAt()).isEqualTo(deadline);
        });
        assertThat(members.calls.get()).isZero();
    }

    @Test
    void expireIfDueAtExactDeadlineEndsButJustBeforeDoesNot() { // BC-T023 경계
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        broadcast.interrupt(session, T0.plusSeconds(10));
        Instant deadline = broadcast.getReconnectDeadlineAt();

        assertThat(service(deadline.minusNanos(1_000)).expireIfDue(ID, deadline))
                .isEqualTo(BroadcastTransitionResult.REJECTED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(published).isEmpty();

        assertThat(service(deadline).expireIfDue(ID, deadline)).isEqualTo(BroadcastTransitionResult.CHANGED);
    }

    @Test
    void expireIfDueRereadsLatestStateAndIgnoresChangedTargets() { // BC-T023 재조회
        UUID first = UUID.randomUUID();
        broadcast.start(first, T0);
        broadcast.interrupt(first, T0.plusSeconds(10));
        Instant oldDeadline = broadcast.getReconnectDeadlineAt();

        // 그사이 재연결됨: 대상이 사라짐
        UUID second = UUID.randomUUID();
        broadcast.resume(second, T0.plusSeconds(20));
        assertThat(service(oldDeadline.plusSeconds(1)).expireIfDue(ID, oldDeadline))
                .isEqualTo(BroadcastTransitionResult.STALE_IGNORED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.LIVE);

        // 새 중단 주기: 이전 주기의 마감으로는 종료하지 않는다
        broadcast.interrupt(second, T0.plusSeconds(30));
        assertThat(service(broadcast.getReconnectDeadlineAt().plusSeconds(1)).expireIfDue(ID, oldDeadline))
                .isEqualTo(BroadcastTransitionResult.STALE_IGNORED);
        assertThat(broadcast.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        assertThat(published).isEmpty();

        repository.stored = null;
        assertThat(service(T0).expireIfDue(ID, oldDeadline)).isEqualTo(BroadcastTransitionResult.NOT_FOUND);
    }

    @Test
    void expireIfDueOptimisticLockFailureBecomesConflict() {
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        broadcast.interrupt(session, T0.plusSeconds(10));
        Instant deadline = broadcast.getReconnectDeadlineAt();
        TransactionOperations failingCommit = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                action.doInTransaction(null);
                throw new ObjectOptimisticLockingFailureException(Broadcast.class, ID);
            }
        };

        assertThat(service(deadline, failingCommit).expireIfDue(ID, deadline))
                .isEqualTo(BroadcastTransitionResult.CONFLICT);
    }

    // ---- 상태·소유 조회 (BC-D056) ----

    @Test
    void statusViewHasFiveFieldsAndDeadlineOnlyWhileInterrupted() { // BC-T064 (BC-D073: streamPathId)
        assertThat(service(T0).findStatus(ID))
                .contains(new BroadcastStatusView(ID, OWNER, BroadcastState.READY, null, PATH));

        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        assertThat(service(T0).findStatus(ID)).get().extracting(BroadcastStatusView::status)
                .isEqualTo(BroadcastState.LIVE);

        broadcast.interrupt(session, T0.plusSeconds(5));
        assertThat(service(T0).findStatus(ID))
                .contains(new BroadcastStatusView(ID, OWNER, BroadcastState.INTERRUPTED,
                        T0.plusSeconds(185), PATH));

        broadcast.end(T0.plusSeconds(6));
        assertThat(broadcast.getReconnectDeadlineAt()).isNotNull(); // DB에는 마감이 남는다(BC-D020).
        assertThat(service(T0).findStatus(ID))
                .contains(new BroadcastStatusView(ID, OWNER, BroadcastState.ENDED, null, PATH));
        assertThat(BroadcastStatusView.class.getRecordComponents()).hasSize(5);
    }

    // ---- 송출 경로 조회 (BC-D073) ----

    @Test
    void statusByStreamPathIdReturnsSameViewAsIdLookup() { // BC-T077
        ReflectionTestUtils.setField(broadcast, "id", ID);
        UUID session = UUID.randomUUID();
        broadcast.start(session, T0);
        broadcast.interrupt(session, T0.plusSeconds(5));

        assertThat(service(T0).findStatusByStreamPathId(PATH)).isEqualTo(service(T0).findStatus(ID))
                .contains(new BroadcastStatusView(ID, OWNER, BroadcastState.INTERRUPTED, T0.plusSeconds(185), PATH));
    }

    @Test
    void statusByStreamPathIdIsEmptyForMissingOrDeletedBroadcast() { // BC-T077
        ReflectionTestUtils.setField(broadcast, "id", ID);
        assertThat(service(T0).findStatusByStreamPathId("b".repeat(32))).isEmpty();
        broadcast.softDelete(T0);
        assertThat(service(T0).findStatusByStreamPathId(PATH)).isEmpty();
    }

    @Test
    void statusByStreamPathIdRejectsMalformedValueWithoutQuery() { // BC-T077
        for (String malformed : new String[] {null, "", "A".repeat(32), "a".repeat(31), "a".repeat(33), "g".repeat(32),
                "../" + "a".repeat(29)}) {
            assertThat(service(T0).findStatusByStreamPathId(malformed)).as(String.valueOf(malformed)).isEmpty();
        }
        assertThat(repository.pathLookups).isZero();
    }

    @Test
    void statusViewIsEmptyForMissingOrDeletedBroadcast() {
        broadcast.softDelete(T0);
        assertThat(service(T0).findStatus(ID)).isEmpty();
        repository.stored = null;
        assertThat(service(T0).findStatus(ID)).isEmpty();
    }

    @Test
    void publicStateValuesMatchDomainStatus() {
        assertThat(Arrays.stream(BroadcastState.values()).map(Enum::name))
                .containsExactlyElementsOf(Arrays.stream(BroadcastStatus.values()).map(Enum::name).toList());
    }

    @Test
    void liveBroadcastsCarryOnlyIdAndCurrentSession() { // BC-T078
        assertThat(service(T0).findLiveBroadcasts(7, 100)).containsExactly(new LiveBroadcast(107, new UUID(0, 1)));
    }

    private BroadcastLifecycleService service(Instant now) {
        return service(now, TransactionOperations.withoutTransaction());
    }

    private BroadcastLifecycleService service(Instant now, TransactionOperations transactions) {
        return new BroadcastLifecycleService(repository, members, Clock.fixed(now, ZoneOffset.UTC), published::add,
                transactions);
    }

    /** 삭제 제외 조회만 쓰는 저장소 대역. id는 조회 키로만 쓴다. */
    private static final class FakeRepository implements BroadcastRepository {
        Broadcast stored;
        int pathLookups;

        @Override
        public Optional<Broadcast> findActiveByStreamPathId(String streamPathId) {
            pathLookups++;
            if (stored == null || !stored.getStreamPathId().equals(streamPathId) || stored.getDeletedAt() != null) {
                return Optional.empty();
            }
            return Optional.of(stored);
        }

        @Override
        public Optional<Broadcast> findActiveById(Long id) {
            if (stored == null || id != ID || stored.getDeletedAt() != null) {
                return Optional.empty();
            }
            return Optional.of(stored);
        }

        @Override
        public Optional<Broadcast> findActiveWithSessionsById(Long id) {
            return findActiveById(id); // 메모리 대역은 이력을 함께 들고 있다
        }

        @Override
        public Broadcast save(Broadcast broadcast) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findById(Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Page<Broadcast> findActiveByOwner(Long ownerId, int page, int size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Page<Broadcast> findPublic(String keyword, int page, int size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ExpiryTarget> findExpiredInterrupted(Instant now, ExpiryTarget after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ReconcileTarget> findLiveAfter(long afterId, int limit) {
            return List.of(new ReconcileTarget(afterId + limit, new UUID(0, 1)));
        }

        @Override
        public List<ReconcileTarget> findLiveTargets() {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ReconcileTarget> findLiveAmong(Collection<Long> ids) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeMembers implements MemberQueryApi {
        final Set<Long> active = new HashSet<>();
        final AtomicInteger calls = new AtomicInteger();
        RuntimeException failure;

        @Override
        public boolean isActive(long memberId) {
            calls.incrementAndGet();
            if (failure != null) {
                throw failure;
            }
            return active.contains(memberId);
        }

        @Override
        public Optional<MemberSummary> findById(long memberId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<MemberSummary> findAllByIds(Collection<Long> memberIds) {
            throw new UnsupportedOperationException();
        }
    }
}
