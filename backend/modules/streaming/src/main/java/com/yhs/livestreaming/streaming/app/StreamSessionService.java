package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 송출 세션 생성(ST-D012). 같은 방송의 유효 세션이 PREPARING이면 닫고(만료 전 CLOSED, 만료 FAILED, ST-D013) 새 세션을 만들고,
 * CONNECTING·ACTIVE·STOPPING이면 거부한다. 예외로 호출자가 대체 대상으로 지정한 만료 CONNECTING은 FAILED로 닫는다(ST-D023). 자격증명 원문 생성·해시 변환은 하지 않고 해시와 만료 시각을 받는다(ST-BE-04).
 *
 * <p>호출자 트랜잭션 밖에서만 받고({@code NEVER}), {@link TransactionOperations}로 자기 트랜잭션을 commit까지 마친다(같은 클래스 안의
 * {@code @Transactional} 메서드 호출에 기대지 않는다). 기존 세션 닫기는 바로 flush해 UPDATE를 먼저 실행하고 새 세션을 INSERT한다
 * (Hibernate 기본 flush 순서는 INSERT가 먼저라 부분 UNIQUE에 걸린다). 새 INSERT도 바로 flush해 제약 위반이 commit 전, 트랜잭션 안에서
 * 드러나게 하고 둘 다 함께 롤백된다. 예상된 경쟁의 판정은 out 계층이 하고 포트 예외 {@link StreamSessionConflictException}으로
 * 알린다. 이 서비스는 트랜잭션이 롤백까지 끝난 바깥에서 그 예외만 {@link StreamSessionOpenResult#CONFLICT}로 바꾸고, 다른 예외(예:
 * 자격증명 해시 중복)는 그대로 전파한다. 자동 재시도는 없다.
 */
@Service
public class StreamSessionService {

    private final StreamSessionRepository sessions;
    private final Clock clock;
    private final TransactionOperations transactions;

    StreamSessionService(StreamSessionRepository sessions, Clock clock, TransactionOperations transactions) {
        this.sessions = sessions;
        this.clock = clock;
        this.transactions = transactions;
    }

    /** 새 PREPARING 세션을 연다. 기존 CONNECTING은 대체하지 않는다. 트랜잭션 밖에서 호출해야 한다. */
    @Transactional(propagation = Propagation.NEVER)
    public StreamSessionOpenResult open(UUID sessionId, long broadcastId, long publisherId, String credentialHash,
                                        Instant credentialExpiresAt) {
        return open(sessionId, broadcastId, publisherId, credentialHash, credentialExpiresAt, null);
    }

    /**
     * 새 PREPARING 세션을 연다. {@code replacement}가 있으면 기존 유효 세션이 그 ID·연결 식별자의 CONNECTING이고 자격증명이 만료됐을
     * 때만 FAILED로 닫고 새 세션을 만든다(ST-D023 (2)·(3)). 미디어 서버 확인(정상 404)은 호출자가 이 호출 전에, 트랜잭션 밖에서 한다.
     * 트랜잭션 밖에서 호출해야 한다.
     */
    @Transactional(propagation = Propagation.NEVER)
    public StreamSessionOpenResult open(UUID sessionId, long broadcastId, long publisherId, String credentialHash,
                                        Instant credentialExpiresAt, ConnectingReplacement replacement) {
        StreamSession created = StreamSession.prepare(sessionId, broadcastId, publisherId, credentialHash,
                credentialExpiresAt);
        try {
            return transactions.execute(status -> openInTransaction(created, replacement));
        } catch (StreamSessionConflictException conflict) {
            return StreamSessionOpenResult.CONFLICT;
        }
    }

    private StreamSessionOpenResult openInTransaction(StreamSession created, ConnectingReplacement replacement) {
        Optional<StreamSession> existing = sessions.findValidByBroadcastId(created.getBroadcastId());
        if (existing.isPresent()) {
            StreamSession current = existing.get();
            Instant now = Instant.now(clock);
            if (current.getStatus() == StreamSessionStatus.PREPARING) {
                if (current.isCredentialExpired(now)) {
                    current.fail(now);
                } else {
                    current.close(now);
                }
            } else if (isReplaceableConnecting(current, replacement, now)) {
                current.fail(now);
            } else {
                return StreamSessionOpenResult.IN_USE;
            }
            sessions.saveAndFlush(current);
        }
        sessions.saveAndFlush(created);
        return StreamSessionOpenResult.CREATED;
    }

    /** 트랜잭션 안 재확인(ST-D023 (3)): 지정한 세션 ID·연결 식별자의 CONNECTING이고 자격증명이 만료됐는지. */
    private static boolean isReplaceableConnecting(StreamSession current, ConnectingReplacement replacement, Instant now) {
        return replacement != null
                && current.getStatus() == StreamSessionStatus.CONNECTING
                && current.getId().equals(replacement.sessionId())
                && Objects.equals(current.getConnectionId(), replacement.connectionId())
                && current.isCredentialExpired(now);
    }
}
