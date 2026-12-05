package com.yhs.livestreaming.broadcast.domain;

import com.yhs.livestreaming.global.persistence.BaseTimeEntity;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 방송(docs/broadcast/CONTEXT.md, source-plan 3장). 스키마는 Flyway {@code V20261201_1__broadcast_create_broadcasts.sql}이
 * 원본이고 Hibernate는 검증만 한다(ddl-auto=validate).
 *
 * <p>상태 전이 규칙은 이 클래스에 둔다(BC-D019). 허용되지 않은 요청은 예외 대신 {@link TransitionOutcome}으로 사유를 돌려주고
 * 상태를 바꾸지 않는다. 과거 세션 재사용 판정(BC-D059)·회원 ACTIVE·소유권은 app 계층이 한다. 이 클래스는 LIVE 전이가 바뀐
 * 경우에만 그 세션을 사용한 세션 이력에 더해, 상태 변경과 이력이 같은 트랜잭션에 묶이게 한다. 시각은 호출자가 global Clock에서
 * 얻어 넘기고(null이면 상태와 관계없이 예외), DB(TIMESTAMPTZ) 정밀도에 맞춰 마이크로초로 잘라 저장·계산·판정한다. 저장된 값이 모두 마이크로초 단위라
 * {@code floor(now) < deadline}은 {@code now < deadline}과 같다(BC-D010).
 */
@Entity
@Table(name = "broadcasts")
public class Broadcast extends BaseTimeEntity {

    /** 재연결 유예. 마감 = 중단 시각 + 이 값(BC-D010). 다른 모듈과 SQL은 이 값을 따로 정의하지 않는다(BC-D022). */
    public static final Duration RECONNECT_GRACE = Duration.ofSeconds(180);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** member 회원 ID 논리 참조(FK·JPA 연관 없음, module.md 5장). */
    @Column(name = "owner_id", nullable = false, updatable = false)
    private Long ownerId;

    @Column(name = "title", length = 150, nullable = false)
    private String title;

    @Column(name = "description", columnDefinition = "TEXT")
    private String description;

    /** 비밀이 아닌 송출 경로 식별자(BC-D006·BC-D018). 공개 응답에 넣지 않는다. */
    @Column(name = "stream_path_id", length = 128, nullable = false, unique = true, updatable = false)
    private String streamPathId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private BroadcastStatus status;

    /** 현재(또는 마지막) 송출 세션. LIVE 전이가 커밋될 때만 바뀐다(module.md 1장). */
    @Column(name = "active_stream_session_id")
    private UUID activeStreamSessionId;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "interrupted_at")
    private Instant interruptedAt;

    @Column(name = "reconnect_deadline_at")
    private Instant reconnectDeadlineAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /**
     * 사용한 송출 세션 이력(세션 ID → 사용 시각, BC-D059). 지연 로딩이며 밖으로 내보내지 않는다(조회는 {@link #hasUsedStreamSession}).
     * Hibernate는 commit flush에서 이 방송의 UPDATE(version 검사) 뒤에 새 원소만 INSERT한다.
     */
    @ElementCollection
    @CollectionTable(name = "broadcast_stream_sessions", joinColumns = @JoinColumn(name = "broadcast_id"))
    @MapKeyColumn(name = "stream_session_id")
    @Column(name = "used_at", nullable = false)
    private Map<UUID, Instant> usedStreamSessions = new HashMap<>();

    /** 낙관적 잠금(BC-D021). */
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Broadcast() {
    }

    /**
     * READY 방송을 만든다. ownerId는 인증 정보에서, streamPathId는 app의 생성기에서 받는다. 제목·설명 길이 규칙은 입력 계층에서
     * 검증한다(BC-D024).
     */
    public static Broadcast create(Long ownerId, String title, String description, String streamPathId) {
        if (ownerId == null) {
            throw new IllegalArgumentException("ownerId is required");
        }
        requireText(title, "title");
        requireText(streamPathId, "streamPathId");
        Broadcast broadcast = new Broadcast();
        broadcast.ownerId = ownerId;
        broadcast.title = title;
        broadcast.description = description;
        broadcast.streamPathId = streamPathId;
        broadcast.status = BroadcastStatus.READY;
        return broadcast;
    }

    /** 제목·설명만 바꾼다. 동일 값이면 JPA Dirty Checking이 UPDATE를 생략한다(BC-D028). */
    public void updateDetails(String title, String description) {
        requireText(title, "title");
        if (deletedAt != null) {
            throw new IllegalStateException("deleted broadcast cannot be updated");
        }
        this.title = title;
        this.description = description;
    }

    /** READY·ENDED만 논리 삭제한다. 이미 삭제된 경우 최초 삭제 시각을 유지한다(BC-D029). */
    public TransitionOutcome softDelete(Instant now) {
        if (deletedAt != null) {
            return TransitionOutcome.ALREADY_APPLIED;
        }
        if (!isDeletableStatus()) {
            return TransitionOutcome.REJECTED;
        }
        deletedAt = micros(now);
        return TransitionOutcome.CHANGED;
    }

    /** 논리 삭제할 수 있는 상태(READY·ENDED)인지. 화면 안내도 같은 규칙을 쓴다(BC-D029, BC-D043 (2)). */
    public boolean isDeletableStatus() {
        return status == BroadcastStatus.READY || status == BroadcastStatus.ENDED;
    }

    /** 최초 시작(실제 송출 확인): READY → LIVE. */
    public TransitionOutcome start(UUID sessionId, Instant now) {
        requireSession(sessionId);
        Instant at = micros(now);
        if (status == BroadcastStatus.READY) {
            status = BroadcastStatus.LIVE;
            activeStreamSessionId = sessionId;
            startedAt = at;
            usedStreamSessions.put(sessionId, at);
            return TransitionOutcome.CHANGED;
        }
        if (isLiveOn(sessionId)) {
            return TransitionOutcome.ALREADY_APPLIED;
        }
        return TransitionOutcome.REJECTED;
    }

    /** 비정상 중단: 현재 세션의 LIVE → INTERRUPTED, 마감 = 중단 시각 + 180초. */
    public TransitionOutcome interrupt(UUID sessionId, Instant now) {
        requireSession(sessionId);
        Instant at = micros(now);
        if (status == BroadcastStatus.READY) {
            return TransitionOutcome.REJECTED;
        }
        if (!sessionId.equals(activeStreamSessionId) || status == BroadcastStatus.ENDED) {
            return TransitionOutcome.STALE_IGNORED;
        }
        if (status == BroadcastStatus.INTERRUPTED) {
            return TransitionOutcome.ALREADY_APPLIED;
        }
        requireNotBefore(at, startedAt, "startedAt");
        requireNotBefore(at, interruptedAt, "interruptedAt");
        requireNotBefore(at, lastLiveTransitionAt(), "last LIVE transition");
        status = BroadcastStatus.INTERRUPTED;
        interruptedAt = at;
        reconnectDeadlineAt = interruptedAt.plus(RECONNECT_GRACE);
        return TransitionOutcome.CHANGED;
    }

    /**
     * 재연결: INTERRUPTED → LIVE. 마감 전({@code now < reconnectDeadlineAt})이고 현재 세션과 다른 세션일 때만 허용한다.
     * 과거에 쓴 세션인지는 app 계층이 먼저 판정한다(BC-D059). 중단 시각은 남기고 마감은 비운다(BC-D020).
     */
    public TransitionOutcome resume(UUID sessionId, Instant now) {
        requireSession(sessionId);
        Instant at = micros(now);
        if (isLiveOn(sessionId)) {
            return TransitionOutcome.ALREADY_APPLIED;
        }
        if (status != BroadcastStatus.INTERRUPTED
                || sessionId.equals(activeStreamSessionId)
                || !at.isBefore(reconnectDeadlineAt)) {
            return TransitionOutcome.REJECTED;
        }
        requireNotBefore(at, interruptedAt, "interruptedAt");
        status = BroadcastStatus.LIVE;
        activeStreamSessionId = sessionId;
        reconnectDeadlineAt = null;
        usedStreamSessions.put(sessionId, at);
        return TransitionOutcome.CHANGED;
    }

    /** 명시적 종료: LIVE·INTERRUPTED → ENDED. 이미 ENDED면 멱등 성공(BC-D008). */
    public TransitionOutcome end(Instant now) {
        Instant at = micros(now);
        if (status == BroadcastStatus.ENDED) {
            return TransitionOutcome.ALREADY_APPLIED;
        }
        if (status == BroadcastStatus.READY) {
            return TransitionOutcome.REJECTED;
        }
        requireNotBefore(at, startedAt, "startedAt");
        requireNotBefore(at, interruptedAt, "interruptedAt");
        requireNotBefore(at, lastLiveTransitionAt(), "last LIVE transition");
        status = BroadcastStatus.ENDED;
        endedAt = at;
        return TransitionOutcome.CHANGED;
    }

    /** 이 방송에서 LIVE 전이로 현재 세션이 된 적 있는 세션인지(BC-D059). 트랜잭션 안에서 불러야 한다(지연 로딩). */
    public boolean hasUsedStreamSession(UUID sessionId) {
        return usedStreamSessions.containsKey(sessionId);
    }

    /**
     * 마지막 LIVE 전이(최초 시작·재연결) 시각. 재연결 시각은 열이 없고 사용한 세션 이력에만 있다(BC-D020·BC-D059). 중단·종료가
     * 이 시각보다 이르면 입력 오류다. 재연결은 중단 시각 이후만 허용하고 중단이 이 시각 이후만 허용되므로 따로 검사하지 않는다.
     */
    private Instant lastLiveTransitionAt() {
        return usedStreamSessions.values().stream().max(Instant::compareTo).orElse(null);
    }

    private boolean isLiveOn(UUID sessionId) {
        return status == BroadcastStatus.LIVE && sessionId.equals(activeStreamSessionId);
    }

    /**
     * 새 시각이 앞선 시각보다 이르면(시계 역행·잘못된 입력) 상태를 바꾸지 않고 거부한다. DB 시각 선후 CHECK(BC-D022)와 같은 규칙을
     * 도메인에서 먼저 지켜, 도메인은 CHANGED인데 커밋에서 실패하는 일을 막는다. 업무상 허용되지 않는 전이가 아니라 입력 오류라 예외다.
     */
    private static void requireNotBefore(Instant at, Instant earlier, String name) {
        if (earlier != null && at.isBefore(earlier)) {
            throw new IllegalArgumentException("now must not be before " + name);
        }
    }

    private static Instant micros(Instant now) {
        if (now == null) {
            throw new IllegalArgumentException("now is required");
        }
        return now.truncatedTo(ChronoUnit.MICROS);
    }

    private static void requireSession(UUID sessionId) {
        if (sessionId == null) {
            throw new IllegalArgumentException("sessionId is required");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    public Long getId() {
        return id;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getStreamPathId() {
        return streamPathId;
    }

    public BroadcastStatus getStatus() {
        return status;
    }

    public UUID getActiveStreamSessionId() {
        return activeStreamSessionId;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getInterruptedAt() {
        return interruptedAt;
    }

    public Instant getReconnectDeadlineAt() {
        return reconnectDeadlineAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public long getVersion() {
        return version;
    }
}
