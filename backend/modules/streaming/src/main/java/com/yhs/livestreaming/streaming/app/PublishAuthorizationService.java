package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.streaming.domain.SessionTransitionOutcome;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * MediaMTX 외부 HTTP 인증 판정(ST-D019 (4)·ST-D020·ST-D021). 인증 요청 비밀(Basic) 검사는 in 계층 전용 보안 체인이 먼저 한다.
 *
 * <ul>
 *   <li>publish: 자격증명({@code token}) 해시로 세션 조회 → PREPARING·만료 전 → 경로가 그 방송의 {@code live/<streamPathId>} →
 *       송출 허용 ALLOWED·상태 READY 또는 INTERRUPTED(재연결, ST-D034). 세션 {@code id}가 없으면(페이지·OPTIONS) 여기까지만 하고 상태를 바꾸지 않는다. {@code id}가
 *       있으면(WHIP offer) 짧은 쓰기 트랜잭션에서 세션을 다시 읽어 상태·만료를 재검증하고 CONNECTING 전이와 연결 식별자 기록을 한다.
 *       허용은 그 트랜잭션이 커밋된 뒤에만 돌려준다. 낙관적 잠금 충돌은 거부다. 분산 락은 쓰지 않는다.</li>
 *   <li>read: 경로로 broadcast 조회(BC-D073), LIVE·INTERRUPTED만 허용. 자격증명은 보지 않는다.</li>
 *   <li>api: Control API 비밀·사용자 이름(상수 시간 비교)과 허용 IP만 본다. DB·Control API를 부르지 않는다.</li>
 *   <li>그 밖의 action은 거부한다.</li>
 * </ul>
 *
 * <p>거부는 세션 상태를 바꾸지 않는다(ST-D020 (5)). broadcast 조회는 쓰기 트랜잭션 밖에서 한다. 방송·회원 상태 확인 뒤 소비 커밋 전에
 * 방송이 바뀌는 경쟁은 이 판정이 막지 않는다: 송출 확인(ST-BE-05, BC-D054)이 다시 판정하고 거부하면 세션을 FAILED로 닫는다
 * (ST-D011 (3)). 로그에는 action과 결과만 남기고 비밀·자격증명·요청 본문을 남기지 않는다.
 */
@Service
@EnableConfigurationProperties(PublishProperties.class)
public class PublishAuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(PublishAuthorizationService.class);
    private static final Pattern LIVE_PATH = Pattern.compile("live/([0-9a-f]{32})");

    private final StreamSessionRepository sessions;
    private final BroadcastQueryApi broadcasts;
    private final PublishProperties properties;
    private final Clock clock;
    private final TransactionOperations transactions;

    PublishAuthorizationService(StreamSessionRepository sessions, BroadcastQueryApi broadcasts,
                                PublishProperties properties, Clock clock, TransactionOperations transactions) {
        this.sessions = sessions;
        this.broadcasts = broadcasts;
        this.properties = properties;
        this.clock = clock;
        this.transactions = transactions;
    }

    /** 트랜잭션 밖에서 호출해야 한다(소비 전이는 자기 트랜잭션을 커밋까지 마친다). */
    @Transactional(propagation = Propagation.NEVER)
    public MediaMtxAuthResult authorize(MediaMtxAuthRequest request) {
        String action = request.action() == null ? "" : request.action();
        MediaMtxAuthResult result = switch (action) {
            case "publish" -> authorizePublish(request);
            case "read" -> authorizeRead(request.path());
            case "api" -> authorizeApi(request);
            default -> MediaMtxAuthResult.DENIED_ACTION;
        };
        if (!result.allowed()) {
            // 지원하지 않는 action 값은 그대로 남기지 않는다(요청 본문 값 로그 금지)
            log.info("MediaMTX 인증 거부: action={}, result={}",
                    result == MediaMtxAuthResult.DENIED_ACTION ? "other" : action, result);
        }
        return result;
    }

    private MediaMtxAuthResult authorizePublish(MediaMtxAuthRequest request) {
        Optional<String> hash = PublishCredentials.hashOf(request.token());
        if (hash.isEmpty()) {
            return MediaMtxAuthResult.DENIED_CREDENTIAL;
        }
        String connectionId = null;
        if (request.id() != null && !request.id().isBlank()) {
            connectionId = canonicalUuid(request.id());
            if (connectionId == null) {
                return MediaMtxAuthResult.DENIED_CONNECTION_ID;
            }
        }
        Optional<StreamSession> found = sessions.findByCredentialHash(hash.get());
        if (found.isEmpty() || found.get().getStatus() != StreamSessionStatus.PREPARING) {
            return MediaMtxAuthResult.DENIED_CREDENTIAL;
        }
        StreamSession session = found.get();
        if (session.isCredentialExpired(Instant.now(clock))) {
            return MediaMtxAuthResult.DENIED_EXPIRED;
        }
        Optional<BroadcastStatusView> status = broadcasts.findStatus(session.getBroadcastId());
        if (status.isEmpty()) {
            return MediaMtxAuthResult.DENIED_BROADCAST;
        }
        if (!("live/" + status.get().streamPathId()).equals(request.path())) {
            return MediaMtxAuthResult.DENIED_PATH;
        }
        PublishAllowance allowance = broadcasts.checkPublishAllowance(session.getBroadcastId(), session.getPublisherId());
        BroadcastState state = status.get().status();
        if (allowance != PublishAllowance.ALLOWED
                || (state != BroadcastState.READY && state != BroadcastState.INTERRUPTED)) {
            return MediaMtxAuthResult.DENIED_BROADCAST;
        }
        if (connectionId == null) {
            return MediaMtxAuthResult.ALLOWED; // 페이지·OPTIONS: 검증만 하고 상태를 바꾸지 않는다
        }
        return consume(session.getId(), session.getCredentialHash(), connectionId);
    }

    /** 1회 사용 전이(ST-D020 (3)). 쓰기 트랜잭션 안에서 다시 읽고 상태·만료를 재검증한다. 반환은 커밋 뒤다. */
    private MediaMtxAuthResult consume(UUID sessionId, String credentialHash, String connectionId) {
        try {
            return transactions.execute(status -> {
                Optional<StreamSession> reread = sessions.findById(sessionId);
                if (reread.isEmpty() || !reread.get().getCredentialHash().equals(credentialHash)
                        || reread.get().getStatus() != StreamSessionStatus.PREPARING) {
                    return MediaMtxAuthResult.DENIED_CREDENTIAL;
                }
                StreamSession session = reread.get();
                if (session.isCredentialExpired(Instant.now(clock))) {
                    return MediaMtxAuthResult.DENIED_EXPIRED;
                }
                if (session.markConnecting(connectionId) != SessionTransitionOutcome.CHANGED) {
                    return MediaMtxAuthResult.DENIED_CREDENTIAL;
                }
                sessions.saveAndFlush(session);
                return MediaMtxAuthResult.ALLOWED;
            });
        } catch (StreamSessionConflictException conflict) {
            return MediaMtxAuthResult.DENIED_CONFLICT;
        }
    }

    private MediaMtxAuthResult authorizeRead(String path) {
        Matcher matcher = path == null ? null : LIVE_PATH.matcher(path);
        if (matcher == null || !matcher.matches()) {
            return MediaMtxAuthResult.DENIED_READ;
        }
        return broadcasts.findStatusByStreamPathId(matcher.group(1))
                .filter(view -> PlaybackPolicy.isViewable(view.status()))
                .map(view -> MediaMtxAuthResult.ALLOWED)
                .orElse(MediaMtxAuthResult.DENIED_READ);
    }

    private MediaMtxAuthResult authorizeApi(MediaMtxAuthRequest request) {
        boolean user = constantTimeEquals(request.user(), PublishProperties.CONTROL_API_USER);
        boolean secret = constantTimeEquals(request.password(), properties.apiSecret());
        if (user && secret && properties.allowsApiClient(request.ip())) {
            return MediaMtxAuthResult.ALLOWED;
        }
        return MediaMtxAuthResult.DENIED_API;
    }

    private static boolean constantTimeEquals(String presented, String expected) {
        byte[] a = (presented == null ? "" : presented).getBytes(StandardCharsets.UTF_8);
        byte[] b = expected.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b) && presented != null;
    }

    /** 정규 UUID 표기(8-4-4-4-12 hex)일 때만 소문자 표기로 돌려준다. {@code UUID.fromString}은 짧은 구획도 받으므로 다시 비교한다. */
    private static String canonicalUuid(String value) {
        try {
            UUID parsed = UUID.fromString(value);
            String canonical = parsed.toString();
            return canonical.equalsIgnoreCase(value) ? canonical : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
