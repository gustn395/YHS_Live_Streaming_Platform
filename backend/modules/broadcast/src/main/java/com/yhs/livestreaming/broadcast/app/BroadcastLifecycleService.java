package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.app.api.LiveBroadcast;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.BroadcastStatus;
import com.yhs.livestreaming.broadcast.domain.TransitionOutcome;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 송출 생명주기(BC-D051): Streaming용 전이 명령(송출 확인·재연결·비정상 중단·명시적 종료)과 다른 모듈용 조회를 구현한다. 방송 메타데이터 관리({@link BroadcastService})와
 * 책임을 나눈다. 전이 규칙은 Entity 메서드(BC-D019)를 그대로 쓴다.
 *
 * <p>전이 명령은 호출자 트랜잭션 밖에서만 받고({@code NEVER}), {@link TransactionOperations}로 자기 트랜잭션을 commit까지 마친다.
 * commit flush의 낙관적 잠금 충돌({@link ObjectOptimisticLockingFailureException})만 트랜잭션이 끝난 바깥(롤백 뒤)에서
 * {@link BroadcastTransitionResult#CONFLICT}로 바꾸고, 다른 예외는 전파한다. 자동 재시도는 없다(BC-D052·BC-D053).
 */
@Service
public class BroadcastLifecycleService implements BroadcastTransitionApi, BroadcastQueryApi {

    /** 송출 경로 식별자 형식(BC-D018): 소문자 hex 32자. */
    private static final Pattern STREAM_PATH_ID = Pattern.compile("[0-9a-f]{32}");

    private final BroadcastRepository broadcasts;
    private final MemberQueryApi members;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final TransactionOperations transactions;

    BroadcastLifecycleService(BroadcastRepository broadcasts, MemberQueryApi members, Clock clock,
                              ApplicationEventPublisher events, TransactionOperations transactions) {
        this.broadcasts = broadcasts;
        this.members = members;
        this.clock = clock;
        this.events = events;
        this.transactions = transactions;
    }

    /**
     * 삭제 제외 조회 → 소유자 → 회원 ACTIVE → 상태 판정(BC-D054 (1)). INTERRUPTED는 재연결이다: 사용한 세션이면 전이 거부, 아니면
     * Entity {@code resume}(BC-D059). 그 밖은 Entity {@code start}. 판정과 이벤트는 같은 시각을 쓴다(BC-D061). 트랜잭션 밖에서 호출해야 한다.
     */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public BroadcastTransitionResult confirmPublish(long broadcastId, long memberId, UUID streamSessionId) {
        return inOwnTransaction(() -> {
            Optional<Broadcast> found = broadcasts.findActiveWithSessionsById(broadcastId);
            if (found.isEmpty()) {
                return BroadcastTransitionResult.NOT_FOUND;
            }
            Broadcast broadcast = found.get();
            if (broadcast.getOwnerId() != memberId) {
                return BroadcastTransitionResult.NOT_OWNER;
            }
            if (!members.isActive(memberId)) {
                return BroadcastTransitionResult.MEMBER_INACTIVE;
            }
            Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
            if (broadcast.getStatus() == BroadcastStatus.INTERRUPTED) {
                return reconnect(broadcastId, broadcast, streamSessionId, now);
            }
            TransitionOutcome outcome = broadcast.start(streamSessionId, now);
            if (outcome == TransitionOutcome.CHANGED) {
                events.publishEvent(new BroadcastStartedEvent(UUID.randomUUID(), broadcastId, broadcast.getOwnerId(),
                        streamSessionId, broadcast.getStartedAt()));
            }
            return toResult(outcome);
        });
    }

    /** 삭제 제외 조회 → Entity {@code interrupt}. 요청자·회원 상태는 보지 않는다(BC-D054 (2)). 트랜잭션 밖에서 호출해야 한다. */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public BroadcastTransitionResult interrupt(long broadcastId, UUID streamSessionId) {
        return inOwnTransaction(() -> {
            Optional<Broadcast> found = broadcasts.findActiveWithSessionsById(broadcastId);
            if (found.isEmpty()) {
                return BroadcastTransitionResult.NOT_FOUND;
            }
            Broadcast broadcast = found.get();
            TransitionOutcome outcome = broadcast.interrupt(streamSessionId, Instant.now(clock));
            if (outcome == TransitionOutcome.CHANGED) {
                events.publishEvent(new BroadcastInterruptedEvent(UUID.randomUUID(), broadcastId,
                        broadcast.getOwnerId(), streamSessionId, broadcast.getInterruptedAt()));
            }
            return toResult(outcome);
        });
    }

    /**
     * 삭제 제외 조회 → 소유자 → Entity {@code end}(BC-D060). 회원 ACTIVE는 보지 않는다(인증·인가 완화가 아니라 소유자 확인은 필수).
     * 트랜잭션 밖에서 호출해야 한다.
     */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public BroadcastTransitionResult end(long broadcastId, long memberId) {
        return inOwnTransaction(() -> {
            Optional<Broadcast> found = broadcasts.findActiveWithSessionsById(broadcastId);
            if (found.isEmpty()) {
                return BroadcastTransitionResult.NOT_FOUND;
            }
            Broadcast broadcast = found.get();
            if (broadcast.getOwnerId() != memberId) {
                return BroadcastTransitionResult.NOT_OWNER;
            }
            return toResult(endBroadcast(broadcastId, broadcast, Instant.now(clock)));
        });
    }

    /**
     * 자동 종료(BC-D062): 자기 트랜잭션에서 BC-W09와 같은 스냅샷 조회로 다시 읽고, 여전히 같은 중단 주기(마감)의 INTERRUPTED이고
     * {@code now >= 마감}일 때만 종료 로직({@link #endBroadcast})을 쓴다. 종료 시각은 저장된 마감이다. 대상이 사라졌으면(재연결·종료·
     * 새 중단 주기) 오래된 대상 무시, 마감 전이면 전이 거부다. 공개 계약이 아니라 같은 모듈의 자동 종료 작업만 부른다(BC-D062 (5)).
     * 트랜잭션 밖에서 불러야 한다.
     */
    @Transactional(propagation = Propagation.NEVER)
    BroadcastTransitionResult expireIfDue(long broadcastId, Instant expectedDeadline) {
        return inOwnTransaction(() -> {
            Optional<Broadcast> found = broadcasts.findActiveWithSessionsById(broadcastId);
            if (found.isEmpty()) {
                return BroadcastTransitionResult.NOT_FOUND;
            }
            Broadcast broadcast = found.get();
            if (broadcast.getStatus() != BroadcastStatus.INTERRUPTED
                    || !expectedDeadline.equals(broadcast.getReconnectDeadlineAt())) {
                return BroadcastTransitionResult.STALE_IGNORED;
            }
            if (Instant.now(clock).isBefore(expectedDeadline)) {
                return BroadcastTransitionResult.REJECTED;
            }
            return toResult(endBroadcast(broadcastId, broadcast, expectedDeadline));
        });
    }

    /** 재연결 판정: 사용한 세션은 Entity 판정 전에 거부한다(BC-D059 (3)). 바뀌면 이력은 Entity가 같은 트랜잭션에 더한다. */
    private BroadcastTransitionResult reconnect(long broadcastId, Broadcast broadcast, UUID streamSessionId,
                                                Instant now) {
        if (broadcast.hasUsedStreamSession(streamSessionId)) { // 중단된 현재 세션도 사용한 세션이다
            return BroadcastTransitionResult.REJECTED;
        }
        TransitionOutcome outcome = broadcast.resume(streamSessionId, now);
        if (outcome == TransitionOutcome.CHANGED) {
            events.publishEvent(new BroadcastResumedEvent(UUID.randomUUID(), broadcastId, broadcast.getOwnerId(),
                    streamSessionId, now));
        }
        return toResult(outcome);
    }

    /** 종료 전이와 Ended 이벤트(BC-D008·BC-D061). 종료 규칙은 여기 한 곳에 둔다. */
    private TransitionOutcome endBroadcast(long broadcastId, Broadcast broadcast, Instant now) {
        TransitionOutcome outcome = broadcast.end(now);
        if (outcome == TransitionOutcome.CHANGED) {
            events.publishEvent(new BroadcastEndedEvent(UUID.randomUUID(), broadcastId, broadcast.getOwnerId(),
                    broadcast.getActiveStreamSessionId(), broadcast.getEndedAt()));
        }
        return outcome;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BroadcastStatusView> findStatus(long broadcastId) {
        return broadcasts.findActiveById(broadcastId).map(broadcast -> statusView(broadcastId, broadcast));
    }

    /** 형식(소문자 hex 32자, BC-D018)이 아니면 조회하지 않는다(BC-D073). */
    @Override
    @Transactional(readOnly = true)
    public Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId) {
        if (streamPathId == null || !STREAM_PATH_ID.matcher(streamPathId).matches()) {
            return Optional.empty();
        }
        return broadcasts.findActiveByStreamPathId(streamPathId).map(broadcast -> statusView(broadcast.getId(), broadcast));
    }

    private static BroadcastStatusView statusView(long broadcastId, Broadcast broadcast) {
        return new BroadcastStatusView(broadcastId, broadcast.getOwnerId(),
                BroadcastState.valueOf(broadcast.getStatus().name()),
                broadcast.getStatus() == BroadcastStatus.INTERRUPTED ? broadcast.getReconnectDeadlineAt() : null,
                broadcast.getStreamPathId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<LiveBroadcast> findLiveBroadcasts(long afterBroadcastId, int limit) {
        return broadcasts.findLiveAfter(afterBroadcastId, limit).stream()
                .map(target -> new LiveBroadcast(target.broadcastId(), target.streamSessionId()))
                .toList();
    }

    /** 존재 → 소유자 → 회원 ACTIVE → 상태 순서(BC-D055). 결과는 전이를 보장하지 않는다. */
    @Override
    @Transactional(readOnly = true)
    public PublishAllowance checkPublishAllowance(long broadcastId, long memberId) {
        Optional<Broadcast> found = broadcasts.findActiveById(broadcastId);
        if (found.isEmpty()) {
            return PublishAllowance.NOT_FOUND;
        }
        Broadcast broadcast = found.get();
        if (broadcast.getOwnerId() != memberId) {
            return PublishAllowance.NOT_OWNER;
        }
        if (!members.isActive(memberId)) {
            return PublishAllowance.MEMBER_INACTIVE;
        }
        return switch (broadcast.getStatus()) {
            case READY -> PublishAllowance.ALLOWED;
            case LIVE -> PublishAllowance.ALREADY_LIVE;
            case ENDED -> PublishAllowance.ENDED;
            case INTERRUPTED -> Instant.now(clock).isBefore(broadcast.getReconnectDeadlineAt())
                    ? PublishAllowance.ALLOWED : PublishAllowance.RECONNECT_DEADLINE_PASSED;
        };
    }

    private BroadcastTransitionResult inOwnTransaction(Supplier<BroadcastTransitionResult> work) {
        try {
            return transactions.execute(status -> work.get());
        } catch (ObjectOptimisticLockingFailureException conflict) {
            return BroadcastTransitionResult.CONFLICT;
        }
    }

    private static BroadcastTransitionResult toResult(TransitionOutcome outcome) {
        return switch (outcome) {
            case CHANGED -> BroadcastTransitionResult.CHANGED;
            case ALREADY_APPLIED -> BroadcastTransitionResult.ALREADY_APPLIED;
            case STALE_IGNORED -> BroadcastTransitionResult.STALE_IGNORED;
            case REJECTED -> BroadcastTransitionResult.REJECTED;
        };
    }
}
