package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.LiveBroadcast;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 송출 세션·방송 상태를 MediaMTX의 실제 송출과 맞추는 대사 한 주기(ST-D039~ST-D041). 실행 간격과 스레드는 in 계층이 정하고, 한 번에
 * 한 스레드만 부른다.
 *
 * <p>네 작업은 서로 독립이라 하나가 실패해도 나머지를 한다. 작업마다 한 주기에 {@value #BATCH}건까지 처리하고, 실패한 대상도 지나쳐
 * 다음 주기에는 그다음 대상부터 이어 가며, 끝에 닿으면 처음부터 다시 본다. 장애가 {@value #MAX_OUTAGES}번 이어지면 그 작업을 이번
 * 주기에서 멈춘다(대상마다 Timeout을 기다리지 않게). 다시 하는 것은 다음 주기뿐이고 그 안에서 재시도하지 않는다. 실패한 조회를 근거로
 * 상태를 바꾸거나 끊지 않는다.
 *
 * <p>남은 송출 차단은 회원이 ACTIVE가 아니게 된 방송자의 유효한 송출도 끊는다(ST-D050). 판정은 broadcast 송출 허용 조회이고, 끊긴 것을
 * 확인했을 때만 끊김 처리를 한다. 차단 시각은 보장하지 않는다(주기·처리량 상한·장애에 따라 늦어진다).
 */
@Service
public class StreamReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(StreamReconciliationService.class);
    private static final int BATCH = 100;
    private static final int MAX_OUTAGES = 3;
    private static final UUID FIRST = new UUID(0, 0);

    private static final String EXPIRE = "만료 송출 세션 정리";
    private static final String CORRECT = "송출 신호 보정";
    private static final String LIVE = "끝난 송출의 LIVE 방송 중단";
    private static final String KICK = "남은 송출 차단";
    private static final String DUPLICATE = "송출 세션 식별";
    private static final String DUPLICATE_CHECK = "송출 세션 식별 재확인";

    private final StreamSessionRepository sessions;
    private final BroadcastQueryApi broadcasts;
    private final BroadcastTransitionApi transitions;
    private final MediaSessionReader reader;
    private final MediaSessionKicker kicker;
    private final PublishSignalService signals;
    private final StreamStopService stops;
    private final Clock clock;
    private final TransactionOperations transactions;
    private final RepeatedFailureLog failures;

    /** 작업별로 마지막에 본 대상. 다음 주기는 그 뒤부터다. 재시작하면 처음부터 시작한다(ST-D039 (2)). */
    private UUID lastExpired = FIRST;
    private UUID lastCorrected = FIRST;
    private long lastLive;
    private String lastKicked = "";
    private String lastDuplicate = "";
    /** 둘 이상의 세션이 쓰던 연결. 풀린 것을 다시 조회해 확인한 뒤에만 지운다. */
    private final Set<UUID> duplicated = new HashSet<>();

    StreamReconciliationService(StreamSessionRepository sessions, BroadcastQueryApi broadcasts,
                                BroadcastTransitionApi transitions, MediaSessionReader reader, MediaSessionKicker kicker,
                                PublishSignalService signals, StreamStopService stops, Clock clock,
                                TransactionOperations transactions) {
        this.sessions = sessions;
        this.broadcasts = broadcasts;
        this.transitions = transitions;
        this.reader = reader;
        this.kicker = kicker;
        this.signals = signals;
        this.stops = stops;
        this.clock = clock;
        this.transactions = transactions;
        this.failures = new RepeatedFailureLog(log, clock);
    }

    /** 트랜잭션 밖에서 호출해야 한다(대상마다 따로 커밋하고, MediaMTX 호출을 트랜잭션 밖에 둔다). */
    @Transactional(propagation = Propagation.NEVER)
    public void reconcile() {
        run(EXPIRE, this::expirePreparing);
        run(CORRECT, this::correctSessions);
        run(LIVE, this::interruptLeftLive);
        run(KICK, this::kickLeftPublishers);
    }

    /** 사용 시점이 오지 않은 만료 PREPARING을 FAILED로 정리한다(ST-D039 (4)). */
    private void expirePreparing() {
        Instant now = Instant.now(clock);
        List<StreamSession> batch = sessions.findExpiredPreparingAfter(now, lastExpired, BATCH);
        boolean all = forEach(EXPIRE, batch, () -> false, session -> lastExpired = session.getId(), found -> {
            transactions.executeWithoutResult(status -> sessions.findById(found.getId())
                    .filter(session -> session.getStatus() == StreamSessionStatus.PREPARING)
                    .ifPresent(session -> {
                        session.fail(now);
                        sessions.saveAndFlush(session);
                    }));
            return true;
        });
        if (all && batch.size() < BATCH) {
            lastExpired = FIRST;
        }
    }

    /** 놓친 시작·끊김 신호를 실제 송출 상태로 보정한다(ST-D040 (1)). */
    private void correctSessions() {
        List<StreamSession> batch = sessions.findConnectedAfter(lastCorrected, BATCH);
        boolean all = forEach(CORRECT, batch, () -> false, session -> lastCorrected = session.getId(), this::correct);
        if (all && batch.size() < BATCH) {
            lastCorrected = FIRST;
        }
    }

    private boolean correct(StreamSession session) {
        // 세션을 읽은 뒤 조회한다. 연결은 세션보다 먼저 생기므로, 세션이 있는데 연결이 없으면 이미 끝난 연결이다
        Optional<UUID> connectionId = StreamStartService.canonicalUuid(session.getConnectionId());
        if (connectionId.isEmpty()) {
            return true;
        }
        switch (reader.findPublishSession(connectionId.get())) {
            case PUBLISHING -> {
                if (session.getStatus() == StreamSessionStatus.CONNECTING) {
                    return confirmIfPathPublisher(session, connectionId.get());
                }
            }
            case ABSENT -> onlySession(connectionId.get()).ifPresent(signals::onUnavailable);
            case UNKNOWN -> { }
            case UNAVAILABLE -> {
                return false;
            }
        }
        return true;
    }

    /**
     * 경로의 현재 송출자일 때만 시작으로 본다(ST-D044). 연결 성립 뒤 송출자로 등록되지 못하고 끝나는 연결로 방송을 시작하지 않는다. 삭제된
     * 방송은 확인할 경로가 없어 남은 송출 차단에 맡긴다. 조회하는 동안 세션이 끝났을 수 있어 다시 읽은 세션을 넘긴다(ST-D025 (3)).
     * 조회하거나 거부된 송출을 끊다가 미디어 서버 장애를 만나면 false다.
     */
    private boolean confirmIfPathPublisher(StreamSession session, UUID connectionId) {
        Optional<BroadcastStatusView> broadcast = broadcasts.findStatus(session.getBroadcastId());
        if (broadcast.isEmpty()) {
            return true;
        }
        PublishSessionState state = reader.findPathPublisher(broadcast.get().streamPathId(), connectionId);
        if (state == PublishSessionState.PUBLISHING) {
            Optional<StreamSession> latest = onlySession(connectionId);
            return latest.isEmpty() || !signals.onAvailable(latest.get()).kickOutage();
        }
        return state != PublishSessionState.UNAVAILABLE;
    }

    /** 그 연결을 쓰는 세션을 다시 읽는다. 둘 이상이면 어느 쪽인지 알 수 없어 비운다(Hook과 같다). */
    private Optional<StreamSession> onlySession(UUID connectionId) {
        List<StreamSession> found = readByConnection(connectionId);
        if (found.size() > 1) {
            reportDuplicate(connectionId);
            return Optional.empty();
        }
        return found.stream().findFirst();
    }

    /**
     * 지금 DB에 있는 값을 읽는다. {@code NEVER}는 트랜잭션은 없어도 동기화를 켜서, 자기 트랜잭션이 없는 조회들이 한 주기 동안 영속성
     * 컨텍스트 하나를 함께 쓴다. 그대로 읽으면 앞에서 읽은 낡은 엔티티가 나오므로 새 트랜잭션(새 영속성 컨텍스트)에서 읽는다.
     */
    private List<StreamSession> readByConnection(UUID connectionId) {
        return transactions.execute(status -> sessions.findByConnectionId(connectionId.toString()));
    }

    private void reportDuplicate(UUID connectionId) {
        duplicated.add(connectionId);
        failures.failed(DUPLICATE, "연결 식별자 중복");
    }

    /**
     * 다시 조회해 겹치지 않거나, 송출이 끝나고 유효한 세션도 남지 않은 중복을 지운다. 다른 작업처럼 한 주기 {@value #BATCH}건, 지난번
     * 다음 연결부터 보고, 조회에 실패한 연결은 남긴다. 모두 풀리면 복구를 남긴다.
     */
    private void checkDuplicates(List<UUID> publishing) {
        if (duplicated.isEmpty()) {
            return;
        }
        Set<UUID> listed = new HashSet<>(publishing);
        List<UUID> batch = afterLast(duplicated, lastDuplicate).stream().limit(BATCH).toList();
        forEach(DUPLICATE_CHECK, batch, () -> false, connectionId -> lastDuplicate = connectionId.toString(),
                connectionId -> {
                    List<StreamSession> found = readByConnection(connectionId);
                    if (found.size() <= 1
                            || !listed.contains(connectionId) && found.stream().noneMatch(StreamSession::isValid)) {
                        duplicated.remove(connectionId);
                    }
                    return true;
                });
        if (duplicated.isEmpty()) {
            failures.recovered(DUPLICATE);
        }
    }

    /** 현재 세션이 끝났거나 없는데 LIVE로 남은 방송을 중단한다(ST-D040 (2)). */
    private void interruptLeftLive() {
        List<LiveBroadcast> batch = broadcasts.findLiveBroadcasts(lastLive, BATCH);
        boolean all = forEach(LIVE, batch, () -> false, live -> lastLive = live.broadcastId(), live -> {
            UUID sessionId = live.activeStreamSessionId();
            // 세션 조회가 실패하면 예외로 빠져나간다. 조회에 성공했는데 없을 때만 "세션 없음"이다
            if (sessionId != null && sessions.findById(sessionId).filter(StreamSession::isValid).isEmpty()) {
                transitions.interrupt(live.broadcastId(), sessionId);
            }
            return true;
        });
        if (all && batch.size() < BATCH) {
            lastLive = 0;
        }
    }

    /**
     * 허용 근거가 없는 송출을 끊는다(ST-D041). 목록을 먼저, DB를 나중에 읽는다. 연결 성립은 인증 커밋 뒤라 목록에 있는 정상 송출은 DB에
     * 있다. 목록은 전부 훑고 종료 시도만 {@value #BATCH}번으로 제한한다(DB 조회 수·걸리는 시간의 상한은 아니다). 목록을 읽은 주기에는
     * 차단이 상한·장애로 멈췄어도 기억한 중복 연결을 다시 확인한다.
     */
    private void kickLeftPublishers() {
        Optional<List<UUID>> publishing = reader.findPublishingConnections();
        if (publishing.isEmpty()) {
            return;
        }
        Attempts attempts = new Attempts();
        forEach(KICK, afterLast(publishing.get(), lastKicked), () -> attempts.count >= BATCH,
                connectionId -> lastKicked = connectionId.toString(), connectionId -> kickIfLeft(connectionId, attempts));
        run(DUPLICATE_CHECK, () -> checkDuplicates(publishing.get()));
    }

    /** 지난 주기에 마지막으로 본 연결 다음부터 한 바퀴. */
    private static List<UUID> afterLast(Collection<UUID> connections, String last) {
        List<UUID> sorted = connections.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        List<UUID> rotated = new ArrayList<>(sorted.stream().filter(id -> id.toString().compareTo(last) > 0).toList());
        rotated.addAll(sorted.stream().filter(id -> id.toString().compareTo(last) <= 0).toList());
        return rotated;
    }

    private boolean kickIfLeft(UUID connectionId, Attempts attempts) {
        List<StreamSession> found = readByConnection(connectionId);
        if (found.size() > 1) {
            reportDuplicate(connectionId);
            return true;
        }
        if (found.isEmpty()) {
            attempts.count++;
            return kicker.kick(connectionId) != MediaKickResult.RETRYABLE;
        }
        StreamSession session = found.get(0);
        if (session.isValid() && session.getStatus() != StreamSessionStatus.STOPPING && isOpen(session.getBroadcastId())) {
            if (isPublisherInactive(session)) {
                return kickInactive(session, connectionId, attempts);
            }
            return true;
        }
        attempts.count++;
        return stops.stopOnce(session.getId(), connectionId) != MediaKickResult.RETRYABLE;
    }

    /** 송출 허용 조회가 회원 비ACTIVE인지. 조회 예외는 판정할 수 없는 것이라 그대로 던져 장애로 센다(ST-D050 (1)). */
    private boolean isPublisherInactive(StreamSession session) {
        return broadcasts.checkPublishAllowance(session.getBroadcastId(), session.getPublisherId())
                == PublishAllowance.MEMBER_INACTIVE;
    }

    /**
     * 비ACTIVE 회원의 송출을 끊는다. 끊긴 것을 확인했을 때만 끊김 신호와 같은 처리를 하고, 그 밖에는 상태를 바꾸지 않고 다음 주기에
     * 다시 한다(ST-D050 (2)). 끊김 처리는 세션을 다시 읽으므로 Hook이 먼저 처리했어도 마감을 늘리지 않는다.
     */
    private boolean kickInactive(StreamSession session, UUID connectionId, Attempts attempts) {
        attempts.count++;
        MediaKickResult result = kicker.kick(connectionId);
        if (result == MediaKickResult.STOPPED) {
            signals.onUnavailable(session);
            log.info("회원 비활성 송출 차단"); // 식별자는 남기지 않는다
        }
        return result != MediaKickResult.RETRYABLE;
    }

    /** 종료되지 않았고 삭제되지 않은 방송인지. */
    private boolean isOpen(long broadcastId) {
        return broadcasts.findStatus(broadcastId).filter(view -> view.status() != BroadcastState.ENDED).isPresent();
    }

    private void run(String task, Runnable work) {
        if (Thread.currentThread().isInterrupted()) {
            return; // 앱 종료
        }
        try {
            work.run();
        } catch (RuntimeException ex) {
            failures.failed(task, causeOf(ex));
        }
    }

    /**
     * 대상마다 실패를 격리해 처리한다. {@code work}는 미디어 서버 장애면 false다. 예외도 장애로 센다. 세션 경쟁은 다음 주기에 다시 볼
     * 일이라 실패가 아니다. 모든 대상을 봤으면 true다.
     */
    private <T> boolean forEach(String task, List<T> targets, BooleanSupplier full, Consumer<T> advance,
                                Predicate<T> work) {
        int outages = 0;
        boolean failed = false;
        for (T target : targets) {
            if (outages == MAX_OUTAGES || full.getAsBoolean() || Thread.currentThread().isInterrupted()) {
                return false;
            }
            advance.accept(target);
            try {
                outages = work.test(target) ? 0 : outages + 1;
            } catch (StreamSessionConflictException | OptimisticLockingFailureException conflict) {
                outages = 0;
            } catch (RuntimeException ex) {
                failures.failed(task, causeOf(ex));
                failed = true;
                outages++;
            }
        }
        if (!failed) {
            failures.recovered(task);
        }
        return true;
    }

    /** 예외 메시지에는 식별자가 들어갈 수 있어 클래스 이름만 남긴다. */
    private static String causeOf(RuntimeException ex) {
        return "cause=" + NestedExceptionUtils.getMostSpecificCause(ex).getClass().getName();
    }

    private static final class Attempts {
        private int count;
    }
}
