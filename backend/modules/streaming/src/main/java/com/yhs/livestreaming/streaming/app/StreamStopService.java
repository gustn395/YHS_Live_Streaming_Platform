package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 명시적 종료({@code POST /api/v1/broadcasts/{id}/stop}, ST-W13). 방송 종료(ENDED)를 broadcast에 맡겨 먼저 커밋하고, 그 뒤 이
 * 방송의 송출 연결을 미디어 서버에서 끊는다(ST-D036·ST-D037). 차단을 확인하지 못해도 종료는 되돌리지 않고 {@code mediaStopped=false}로
 * 알린다. 다시 요청하면 남은 대상을 다시 찾아 끊는다.
 *
 * <p>DB 변경과 미디어 서버 호출은 서로 다른 트랜잭션·시점이다. 세션 경쟁(@Version 충돌)은 flush·commit 어느 쪽에서 나도 트랜잭션
 * 밖에서 잡아 새로 읽고 다시 한다({@value #MAX_ATTEMPTS}번까지). 그 밖의 DB 오류는 다시 하지 않는다.
 */
@Service
public class StreamStopService {

    private static final Logger log = LoggerFactory.getLogger(StreamStopService.class);
    /** 세션 경쟁 때 최대 시도 횟수(최초 1번 + 재시도 2번). */
    private static final int MAX_ATTEMPTS = 3;

    private final BroadcastTransitionApi transitions;
    private final StreamSessionRepository sessions;
    private final MediaSessionKicker media;
    private final Clock clock;
    private final TransactionOperations transactions;

    StreamStopService(BroadcastTransitionApi transitions, StreamSessionRepository sessions, MediaSessionKicker media,
                      Clock clock, TransactionOperations transactions) {
        this.transitions = transitions;
        this.sessions = sessions;
        this.media = media;
        this.clock = clock;
        this.transactions = transactions;
    }

    /** 트랜잭션 밖에서 호출해야 한다(방송 종료가 커밋된 뒤 미디어를 끊는다). */
    @Transactional(propagation = Propagation.NEVER)
    public StoppedStream stop(long broadcastId, long memberId) {
        endBroadcast(broadcastId, memberId);
        return new StoppedStream(broadcastId, BroadcastState.ENDED, stopMedia(broadcastId));
    }

    private void endBroadcast(long broadcastId, long memberId) {
        BroadcastTransitionResult result = transitions.end(broadcastId, memberId);
        if (result == BroadcastTransitionResult.CONFLICT) {
            result = transitions.end(broadcastId, memberId); // 한 번만 다시(ST-D036)
        }
        switch (result) {
            case CHANGED, ALREADY_APPLIED -> { }
            case NOT_FOUND -> throw rejected(StreamingErrorCode.BROADCAST_NOT_FOUND);
            case NOT_OWNER -> throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "방송을 종료할 권한이 없습니다.");
            case CONFLICT -> throw rejected(StreamingErrorCode.STREAM_SESSION_CONFLICT);
            case REJECTED -> throw rejected(StreamingErrorCode.STREAM_NOT_STOPPABLE);
            // 종료 명령이 주지 않는 결과다
            case STALE_IGNORED, MEMBER_INACTIVE -> throw new IllegalStateException("unexpected end result: " + result);
        }
    }

    /** 끊을 대상의 차단을 모두 확인했는지. 방송은 이미 ENDED이므로 어떤 실패도 예외로 올리지 않는다. */
    private boolean stopMedia(long broadcastId) {
        try {
            for (Target target : retryingConflicts(() -> prepareTargets(broadcastId))) {
                if (!kick(target.connectionId())) {
                    log.warn("송출 연결 종료를 확인하지 못함");
                    return false;
                }
                if (target.valid()) {
                    retryingConflicts(() -> {
                        closeStopped(target.sessionId());
                        return null;
                    });
                }
            }
            return true;
        } catch (RuntimeException ex) {
            // 메시지에 식별자가 들어갈 수 있어 클래스만 남긴다
            log.error("종료 뒤 미디어 차단 실패: type={}, cause={}", ex.getClass().getName(),
                    NestedExceptionUtils.getMostSpecificCause(ex).getClass().getName());
            return false;
        }
    }

    /**
     * 끊기 전의 세션 전이(PREPARING → CLOSED, ACTIVE → STOPPING)를 하고 끊을 대상을 돌려준다. 유효 세션이 먼저, 그다음 최근 순서다.
     */
    private List<Target> prepareTargets(long broadcastId) {
        List<Target> targets = new ArrayList<>();
        for (StreamSession session : sessions.findByBroadcastId(broadcastId)) {
            if (session.getStatus() == StreamSessionStatus.PREPARING) {
                session.close(Instant.now(clock)); // 자격증명을 폐기한다. 아직 연결이 없다
                sessions.saveAndFlush(session);
            } else if (session.getStatus() == StreamSessionStatus.ACTIVE) {
                session.requestStop();
                sessions.saveAndFlush(session);
            }
            if (session.getConnectionId() != null) {
                targets.add(new Target(session.getId(), session.getConnectionId(), session.isValid()));
            }
        }
        targets.sort(Comparator.comparing(Target::valid).reversed()); // 안정 정렬
        return targets;
    }

    private boolean kick(String connectionId) {
        Optional<UUID> id = StreamStartService.canonicalUuid(connectionId);
        if (id.isEmpty()) {
            return false;
        }
        MediaKickResult result = media.kick(id.get());
        if (result == MediaKickResult.RETRYABLE) {
            result = media.kick(id.get()); // 한 번만 다시(ST-D038)
        }
        return result == MediaKickResult.STOPPED;
    }

    /**
     * 대사가 세션 하나의 연결을 끊는다(ST-D041). {@link #stop}과 달리 한 번만 시도하고 예외·결과를 그대로 돌려준다. 다시 하는 것은 다음
     * 주기의 대사다.
     */
    MediaKickResult stopOnce(UUID sessionId, UUID connectionId) {
        transactions.executeWithoutResult(status -> sessions.findById(sessionId)
                .filter(session -> session.getStatus() == StreamSessionStatus.ACTIVE)
                .ifPresent(session -> {
                    session.requestStop();
                    sessions.saveAndFlush(session);
                }));
        MediaKickResult result = media.kick(connectionId);
        if (result == MediaKickResult.STOPPED) {
            transactions.executeWithoutResult(status -> closeStopped(sessionId));
        }
        return result;
    }

    /** 끊는 동안 송출 신호가 먼저 끝낸 세션은 그대로 둔다(ST-D037). */
    private void closeStopped(UUID sessionId) {
        sessions.findById(sessionId).filter(StreamSession::isValid).ifPresent(session -> {
            session.close(Instant.now(clock));
            sessions.saveAndFlush(session);
        });
    }

    /** 트랜잭션 하나로 실행하고, 세션 경쟁이면 새 트랜잭션에서 다시 한다. 횟수를 다 쓰면 마지막 예외를 올린다. */
    private <T> T retryingConflicts(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(status -> work.get());
            } catch (StreamSessionConflictException | OptimisticLockingFailureException conflict) {
                if (attempt == MAX_ATTEMPTS) {
                    throw conflict;
                }
            }
        }
    }

    private static BusinessException rejected(StreamingErrorCode error) {
        return new BusinessException(error, error.detail());
    }

    private record Target(UUID sessionId, String connectionId, boolean valid) {
    }
}
