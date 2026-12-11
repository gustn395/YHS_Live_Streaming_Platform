package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * MediaMTX Hook 송출 신호 처리(ST-D025~ST-D027). 신호는 중복되거나 순서가 바뀔 수 있다.
 *
 * <ul>
 *   <li>시작({@code available}): 세션이 CONNECTING일 때만 송출 확인을 부르고, 커밋된 뒤 세션을 다시 읽어 성공이면 ACTIVE, 거부면
 *       FAILED로 바꾼다. 세션이 끝났으면(거부로 닫혔거나 그사이 끊겼으면) 같은 세션의 비정상 중단을 부른다(보상). 앞선 시도에서
 *       송출 확인만 커밋된 방송이 LIVE로 남지 않게 한다. 이때 끝난 세션의 연결도 한 번 끊는다(ST-D042).</li>
 *   <li>끊김({@code unavailable}): 세션 종료를 먼저 커밋하고 같은 세션의 비정상 중단을 부른다. 이미 끝난 세션이어도 다시 부른다.</li>
 * </ul>
 *
 * <p>세션 변경은 {@code @Version}으로 한쪽이 먼저가 된다. 끊김이 먼저면 시작 쪽 재확인이, 시작이 먼저면 끊김 쪽이 비정상 중단을 송출
 * 확인 뒤에 부르므로 끊긴 세션이 LIVE로 남지 않는다. 비정상 중단은 현재 세션의 LIVE만 바꾸므로 반복해도 안전하다(BC-D054).
 * 두 모듈의 쓰기는 서로 다른 트랜잭션이고(BC-D053), 그 사이의 실패는 {@link PublishSignalResult#RETRY}로 알려 재전송에 맡긴다(ST-D026).
 */
@Service
public class PublishSignalService {

    private static final Logger log = LoggerFactory.getLogger(PublishSignalService.class);
    private static final String AVAILABLE = "available";
    private static final String UNAVAILABLE = "unavailable";
    /** MediaMTX v1.21.4의 WebRTC 송출자 종류({@code MTX_SOURCE_TYPE}). */
    private static final String WEBRTC_SOURCE = "webRTCSession";
    private static final Pattern LIVE_PATH = Pattern.compile("live/[0-9a-f]{32}");

    private final StreamSessionRepository sessions;
    private final BroadcastQueryApi broadcasts;
    private final BroadcastTransitionApi transitions;
    private final MediaSessionKicker media;
    private final Clock clock;
    private final TransactionOperations transactions;

    PublishSignalService(StreamSessionRepository sessions, BroadcastQueryApi broadcasts, BroadcastTransitionApi transitions,
                         MediaSessionKicker media, Clock clock, TransactionOperations transactions) {
        this.sessions = sessions;
        this.broadcasts = broadcasts;
        this.transitions = transitions;
        this.media = media;
        this.clock = clock;
        this.transactions = transactions;
    }

    /** 트랜잭션 밖에서 호출해야 한다(세션 쓰기와 broadcast 전이가 각자 커밋한다). */
    @Transactional(propagation = Propagation.NEVER)
    public PublishSignalResult handle(PublishSignal signal) {
        boolean available = AVAILABLE.equals(signal.event());
        String connectionId = canonicalUuid(signal.sourceId());
        if (!available && !UNAVAILABLE.equals(signal.event())
                || !WEBRTC_SOURCE.equals(signal.sourceType())
                || connectionId == null
                || signal.path() == null || !LIVE_PATH.matcher(signal.path()).matches()) {
            log.warn("송출 신호 형식 오류로 무시");
            return PublishSignalResult.INVALID;
        }
        String event = available ? AVAILABLE : UNAVAILABLE;
        try {
            PublishSignalResult result = process(available, connectionId, signal.path());
            if (result != PublishSignalResult.HANDLED) {
                log.warn("송출 신호 미처리: event={}, result={}", event, result);
            }
            return result;
        } catch (StreamSessionConflictException conflict) {
            log.warn("송출 신호 처리 중 세션 동시 변경: event={}", event);
            return PublishSignalResult.RETRY;
        } catch (RuntimeException ex) {
            // 커밋 여부를 단정하지 않는다. 재전송이 최신 상태를 다시 읽는다(ST-D026). 메시지에 식별자가 들어갈 수 있어 클래스만 남긴다
            log.error("송출 신호 처리 실패: event={}, type={}, cause={}", event, ex.getClass().getName(),
                    NestedExceptionUtils.getMostSpecificCause(ex).getClass().getName());
            return PublishSignalResult.RETRY;
        }
    }

    private PublishSignalResult process(boolean available, String connectionId, String path) {
        List<StreamSession> found = sessions.findByConnectionId(connectionId);
        if (found.isEmpty()) {
            log.warn("송출 신호의 세션이 없음");
            return PublishSignalResult.HANDLED;
        }
        if (found.size() > 1) {
            return PublishSignalResult.AMBIGUOUS;
        }
        StreamSession session = found.get(0);
        // 방송이 없으면(삭제) 비교할 경로가 없다. 송출 확인·중단 명령이 NOT_FOUND로 판정한다
        boolean otherPath = broadcasts.findStatus(session.getBroadcastId())
                .filter(view -> !path.equals("live/" + view.streamPathId()))
                .isPresent();
        if (otherPath) {
            return PublishSignalResult.INVALID;
        }
        return available ? onAvailable(session).result() : onUnavailable(session);
    }

    /**
     * 시작 신호 처리. 신호가 유실된 송출에는 대사가 부른다(ST-D040). 방금 읽은 세션을 받는다. 그래도 읽은 뒤 끝날 수 있어 송출 확인 뒤
     * 다시 읽고 보상한다(ST-D025).
     */
    StartOutcome onAvailable(StreamSession session) {
        if (!session.isValid()) {
            return interruptAndKick(session);
        }
        if (session.getStatus() != StreamSessionStatus.CONNECTING) {
            return new StartOutcome(PublishSignalResult.HANDLED, false); // 이미 확인됐거나 종료 중이다
        }
        BroadcastTransitionResult result = transitions.confirmPublish(session.getBroadcastId(), session.getPublisherId(),
                session.getId());
        if (result == BroadcastTransitionResult.CONFLICT) {
            return new StartOutcome(PublishSignalResult.RETRY, false);
        }
        boolean confirmed = result == BroadcastTransitionResult.CHANGED
                || result == BroadcastTransitionResult.ALREADY_APPLIED;
        if (!confirmed) {
            log.info("송출 확인 거부: result={}", result);
        }
        return settle(session.getId(), confirmed) ? new StartOutcome(PublishSignalResult.HANDLED, false)
                : interruptAndKick(session);
    }

    /**
     * 송출 확인 뒤 세션을 다시 읽어 결과를 반영한다. 반영한 뒤 세션이 끝난 상태(거부로 FAILED, 또는 그사이 끊김)면 false다.
     * 거부여도 중복 신호가 먼저 ACTIVE로 만든 세션은 바꾸지 않고 true다.
     */
    private boolean settle(UUID sessionId, boolean confirmed) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            StreamSession session = reread(sessionId);
            if (session.getStatus() == StreamSessionStatus.CONNECTING) {
                Instant now = Instant.now(clock);
                if (confirmed) {
                    session.markActive(now);
                } else {
                    session.fail(now);
                }
                sessions.saveAndFlush(session);
            }
            return session.isValid();
        }));
    }

    /** 끊김 신호 처리. 신호가 유실된 끊김에는 대사가 부른다(ST-D040). */
    PublishSignalResult onUnavailable(StreamSession found) {
        transactions.executeWithoutResult(status -> {
            StreamSession session = reread(found.getId());
            if (!session.isValid()) {
                return;
            }
            Instant now = Instant.now(clock);
            if (session.getStatus() == StreamSessionStatus.CONNECTING) {
                session.fail(now);
            } else {
                session.close(now);
            }
            sessions.saveAndFlush(session);
        });
        return interrupt(found);
    }

    /**
     * 끝난 세션의 송출이 시작됐다(송출 확인 거부 등). 비정상 중단(보상)을 마친 뒤 그 연결을 한 번 끊는다(ST-D042). 끊지 못해도 신호
     * 처리 결과는 같고 대사가 다시 시도한다(ST-D041). 이미 사라진 연결이면 아무 일도 없다.
     */
    private StartOutcome interruptAndKick(StreamSession session) {
        PublishSignalResult result = interrupt(session);
        if (result != PublishSignalResult.HANDLED) {
            return new StartOutcome(result, false);
        }
        try {
            boolean outage = StreamStartService.canonicalUuid(session.getConnectionId()).map(media::kick)
                    .filter(kicked -> kicked == MediaKickResult.RETRYABLE)
                    .isPresent();
            return new StartOutcome(result, outage);
        } catch (RuntimeException ex) {
            log.warn("거부된 송출 차단 실패: type={}", ex.getClass().getName());
            return new StartOutcome(result, true);
        }
    }

    private PublishSignalResult interrupt(StreamSession session) {
        return transitions.interrupt(session.getBroadcastId(), session.getId()) == BroadcastTransitionResult.CONFLICT
                ? PublishSignalResult.RETRY
                : PublishSignalResult.HANDLED;
    }

    private StreamSession reread(UUID sessionId) {
        return sessions.findById(sessionId).orElseThrow(() -> new IllegalStateException("stream session disappeared"));
    }

    /** 시작 신호 처리 결과와, 끝난 세션의 연결을 끊다가 미디어 서버 장애를 만났는지(대사의 연속 장애 판단용. Hook 응답에는 쓰지 않는다). */
    record StartOutcome(PublishSignalResult result, boolean kickOutage) {
    }

    /** 정규 UUID 표기일 때만 소문자로 돌려준다(저장 값과 같은 표기). {@code UUID.fromString}은 짧은 구획도 받으므로 다시 비교한다. */
    private static String canonicalUuid(String value) {
        if (value == null) {
            return null;
        }
        try {
            String canonical = UUID.fromString(value).toString();
            return canonical.equalsIgnoreCase(value) ? canonical : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
