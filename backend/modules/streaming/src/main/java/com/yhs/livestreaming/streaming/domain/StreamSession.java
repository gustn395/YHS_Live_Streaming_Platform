package com.yhs.livestreaming.streaming.domain;

import com.yhs.livestreaming.global.persistence.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 송출 세션(docs/streaming/CONTEXT.md, GLOSSARY "송출 세션"). 스키마는 Flyway {@code V20261207_1__streaming_create_stream_sessions.sql}이
 * 원본이다.
 *
 * <p>전이 규칙은 이 클래스에 둔다(ST-D011). 허용되지 않은 전이는 예외 대신 {@link SessionTransitionOutcome#REJECTED}를 돌려주고 아무것도
 * 바꾸지 않는다. 실제 전이를 부르는 쪽(Publish 인증·송출 신호·종료)은 담당 작업이 연결한다.
 *
 * <p>자격증명은 원문이 아니라 SHA-256 해시(소문자 hex 64자)만 가진다(ST-D014). 해시 변환은 이 클래스가 하지 않는다(ST-BE-04).
 * 자격증명 만료({@link #isCredentialExpired})는 세션 상태를 바꾸지 않는다. 만료에 따른 정리는 호출자가 판정 뒤 {@link #fail}로 한다
 * (ST-D013). 시각은 호출자가 global Clock에서 받아 넘기고, DB 정밀도(마이크로초)로 자른다.
 */
@Entity
@Table(name = "stream_sessions")
public class StreamSession extends BaseTimeEntity {

    private static final Pattern CREDENTIAL_HASH = Pattern.compile("[0-9a-f]{64}");

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** broadcast 방송 ID. 다른 모듈 데이터의 논리 참조라 FK·연관을 두지 않는다(module.md 5장). */
    @Column(name = "broadcast_id", nullable = false, updatable = false)
    private Long broadcastId;

    /** 송출자(방송 소유자) 회원 ID. 논리 참조다. */
    @Column(name = "publisher_id", nullable = false, updatable = false)
    private Long publisherId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private StreamSessionStatus status;

    /** MediaMTX 연결 식별자(인증 요청 id·WebRTC 세션 id, module.md 1.4). Publish 인증 통과 때 기록한다. */
    @Column(name = "connection_id", length = 150)
    private String connectionId;

    @Column(name = "credential_hash", length = 64, nullable = false, unique = true, updatable = false)
    private String credentialHash;

    @Column(name = "credential_expires_at", nullable = false, updatable = false)
    private Instant credentialExpiresAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    /** 낙관적 잠금. null이면 새 엔티티로 보아 Spring Data가 SELECT 없이 INSERT한다(UUID를 직접 정하므로). */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected StreamSession() {
    }

    /**
     * PREPARING 세션을 만든다. ID는 호출자가 정한다(broadcast 계약의 {@code streamSessionId}와 같은 값). credentialHash는 자격증명
     * 원문의 SHA-256 소문자 hex 64자다.
     */
    public static StreamSession prepare(UUID id, long broadcastId, long publisherId, String credentialHash,
                                        Instant credentialExpiresAt) {
        if (id == null) {
            throw new IllegalArgumentException("id is required");
        }
        if (credentialHash == null || !CREDENTIAL_HASH.matcher(credentialHash).matches()) {
            throw new IllegalArgumentException("credentialHash must be 64 lowercase hex characters");
        }
        StreamSession session = new StreamSession();
        session.id = id;
        session.broadcastId = broadcastId;
        session.publisherId = publisherId;
        session.credentialHash = credentialHash;
        session.credentialExpiresAt = micros(credentialExpiresAt);
        session.status = StreamSessionStatus.PREPARING;
        return session;
    }

    /** Publish 인증 통과: PREPARING → CONNECTING. 연결 식별자를 기록한다. */
    public SessionTransitionOutcome markConnecting(String connectionId) {
        if (connectionId == null || connectionId.isBlank()) {
            throw new IllegalArgumentException("connectionId is required");
        }
        if (status != StreamSessionStatus.PREPARING) {
            return SessionTransitionOutcome.REJECTED;
        }
        this.connectionId = connectionId;
        status = StreamSessionStatus.CONNECTING;
        return SessionTransitionOutcome.CHANGED;
    }

    /** 실제 송출 시작 확인: CONNECTING → ACTIVE. */
    public SessionTransitionOutcome markActive(Instant now) {
        Instant at = micros(now);
        if (status != StreamSessionStatus.CONNECTING) {
            return SessionTransitionOutcome.REJECTED;
        }
        startedAt = at;
        status = StreamSessionStatus.ACTIVE;
        return SessionTransitionOutcome.CHANGED;
    }

    /** 명시적 종료 요청(ENDED 커밋 뒤): ACTIVE → STOPPING. */
    public SessionTransitionOutcome requestStop() {
        if (status != StreamSessionStatus.ACTIVE) {
            return SessionTransitionOutcome.REJECTED;
        }
        status = StreamSessionStatus.STOPPING;
        return SessionTransitionOutcome.CHANGED;
    }

    /**
     * 정상 종료: 유효 세션 → CLOSED. PREPARING·CONNECTING은 종료 요청·만료 전 대체, ACTIVE는 송출 끊김, STOPPING은 종료 확인이다.
     */
    public SessionTransitionOutcome close(Instant now) {
        Instant at = micros(now);
        if (!status.isValid()) {
            return SessionTransitionOutcome.REJECTED;
        }
        if (startedAt != null && at.isBefore(startedAt)) {
            throw new IllegalArgumentException("close time must not be before startedAt");
        }
        endedAt = at;
        status = StreamSessionStatus.CLOSED;
        return SessionTransitionOutcome.CHANGED;
    }

    /** 실제 송출 전 실패: PREPARING·CONNECTING → FAILED(만료 정리·연결 실패·송출 확인 거부). */
    public SessionTransitionOutcome fail(Instant now) {
        Instant at = micros(now);
        if (status != StreamSessionStatus.PREPARING && status != StreamSessionStatus.CONNECTING) {
            return SessionTransitionOutcome.REJECTED;
        }
        endedAt = at;
        status = StreamSessionStatus.FAILED;
        return SessionTransitionOutcome.CHANGED;
    }

    /** 자격증명 만료 여부: {@code now >= credentialExpiresAt}(ST-D013). 세션 상태와 무관하며 상태를 바꾸지 않는다. */
    public boolean isCredentialExpired(Instant now) {
        return !micros(now).isBefore(credentialExpiresAt);
    }

    /** 유효 세션(끝나지 않은 상태)인지(ST-D012). */
    public boolean isValid() {
        return status.isValid();
    }

    public UUID getId() {
        return id;
    }

    public Long getBroadcastId() {
        return broadcastId;
    }

    public Long getPublisherId() {
        return publisherId;
    }

    public StreamSessionStatus getStatus() {
        return status;
    }

    public String getConnectionId() {
        return connectionId;
    }

    public String getCredentialHash() {
        return credentialHash;
    }

    public Instant getCredentialExpiresAt() {
        return credentialExpiresAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public Long getVersion() {
        return version;
    }

    private static Instant micros(Instant time) {
        if (time == null) {
            throw new IllegalArgumentException("time is required");
        }
        return time.truncatedTo(ChronoUnit.MICROS);
    }
}
