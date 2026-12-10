package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 송출 준비({@code POST /api/v1/broadcasts/{id}/start}, ST-W09). 송출 허용(BC-D055)과 READY를 확인하고, 기존 유효 세션이 만료된
 * CONNECTING이면 트랜잭션 밖에서 MediaMTX 세션을 조회해 정상 404(ABSENT)일 때만 대체 대상으로 넘긴다(ST-D023 (2)·(3)). 새 자격증명을
 * 발급하고(ST-D020 (1)) 세션 생성은 {@link StreamSessionService}가 자기 트랜잭션에서 한다. 거부는 {@link BusinessException}이다
 * (ST-D023 (1)). 자동 재시도는 없다.
 */
@Service
public class StreamStartService {

    private final BroadcastQueryApi broadcasts;
    private final StreamSessionRepository sessions;
    private final StreamSessionService sessionService;
    private final MediaSessionReader media;
    private final PublishProperties properties;
    private final Clock clock;

    StreamStartService(BroadcastQueryApi broadcasts, StreamSessionRepository sessions, StreamSessionService sessionService,
                       MediaSessionReader media, PublishProperties properties, Clock clock) {
        this.broadcasts = broadcasts;
        this.sessions = sessions;
        this.sessionService = sessionService;
        this.media = media;
        this.properties = properties;
        this.clock = clock;
    }

    /** 트랜잭션 밖에서 호출해야 한다(MediaMTX 조회를 DB 트랜잭션 밖에 둔다). */
    @Transactional(propagation = Propagation.NEVER)
    public StartedStream start(long broadcastId, long memberId) {
        switch (broadcasts.checkPublishAllowance(broadcastId, memberId)) {
            case ALLOWED -> { }
            case NOT_FOUND -> throw rejected(StreamingErrorCode.BROADCAST_NOT_FOUND);
            case NOT_OWNER, MEMBER_INACTIVE ->
                    throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "방송을 송출할 권한이 없습니다.");
            case ALREADY_LIVE, ENDED, RECONNECT_DEADLINE_PASSED -> throw rejected(StreamingErrorCode.STREAM_NOT_STARTABLE);
        }
        BroadcastStatusView status = broadcasts.findStatus(broadcastId)
                .orElseThrow(() -> rejected(StreamingErrorCode.BROADCAST_NOT_FOUND));
        if (status.status() != BroadcastState.READY) {
            throw rejected(StreamingErrorCode.STREAM_NOT_STARTABLE);
        }

        ConnectingReplacement replacement = sessions.findValidByBroadcastId(broadcastId)
                .map(this::replacementIfAbsent)
                .orElse(null);

        // DB(timestamptz) 정밀도로 절삭해 응답과 저장 값을 같게 한다(StreamSession도 마이크로초로 저장)
        Instant expiresAt = Instant.now(clock).plus(properties.credentialTtl()).truncatedTo(ChronoUnit.MICROS);
        PublishCredentials.Issued credential = PublishCredentials.issue();
        UUID sessionId = UUID.randomUUID();
        switch (sessionService.open(sessionId, broadcastId, memberId, credential.hash(), expiresAt, replacement)) {
            case CREATED -> { }
            case IN_USE -> throw rejected(StreamingErrorCode.STREAM_SESSION_IN_USE);
            case CONFLICT -> throw rejected(StreamingErrorCode.STREAM_SESSION_CONFLICT);
        }
        return new StartedStream(broadcastId, sessionId, properties.publishUrl(status.streamPathId()),
                credential.value(), expiresAt);
    }

    /**
     * 만료된 CONNECTING이고 MediaMTX가 그 연결이 없다고 정상 응답(ABSENT)했을 때만 대체 대상이다. 만료 전·PUBLISHING·UNKNOWN·연결
     * 식별자 형식 오류는 대상이 아니며, 그러면 세션 생성이 IN_USE로 거부한다. PREPARING 등 다른 상태는 세션 생성이 판정한다.
     */
    private ConnectingReplacement replacementIfAbsent(StreamSession existing) {
        if (existing.getStatus() != StreamSessionStatus.CONNECTING || !existing.isCredentialExpired(Instant.now(clock))) {
            return null;
        }
        Optional<UUID> connectionId = canonicalUuid(existing.getConnectionId());
        if (connectionId.isEmpty() || media.findPublishSession(connectionId.get()) != PublishSessionState.ABSENT) {
            return null;
        }
        return new ConnectingReplacement(existing.getId(), existing.getConnectionId());
    }

    private static Optional<UUID> canonicalUuid(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equalsIgnoreCase(value) ? Optional.of(parsed) : Optional.empty();
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    private static BusinessException rejected(StreamingErrorCode error) {
        return new BusinessException(error, error.detail());
    }
}
