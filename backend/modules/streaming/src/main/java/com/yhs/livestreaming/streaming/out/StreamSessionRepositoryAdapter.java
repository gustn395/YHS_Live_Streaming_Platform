package com.yhs.livestreaming.streaming.out;

import com.yhs.livestreaming.streaming.app.StreamSessionConflictException;
import com.yhs.livestreaming.streaming.app.StreamSessionRepository;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;

/**
 * {@link StreamSessionRepository}의 JPA 구현. {@link #saveAndFlush}에서 예상된 경쟁, 즉 낙관적 잠금 실패와
 * {@value #VALID_SESSION_INDEX} 위반만 {@link StreamSessionConflictException}으로 바꾼다(ST-D012). 그 밖의 제약 위반(예: 자격증명
 * 해시 중복)은 Spring의 {@code DataIntegrityViolationException} 그대로 올린다. {@link #save}는 바꾸지 않는다.
 */
@Repository
public class StreamSessionRepositoryAdapter implements StreamSessionRepository {

    static final String VALID_SESSION_INDEX = "ux_stream_sessions_valid_broadcast";

    /** 연결 식별자가 있는 유효 상태. 식별자가 있다는 것은 DB 제약(ck_stream_sessions_status_columns)이 보장한다. */
    private static final Set<StreamSessionStatus> CONNECTED = EnumSet.of(StreamSessionStatus.CONNECTING,
            StreamSessionStatus.ACTIVE, StreamSessionStatus.STOPPING);

    private final StreamSessionJpaRepository jpa;

    public StreamSessionRepositoryAdapter(StreamSessionJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public StreamSession save(StreamSession session) {
        return jpa.save(session);
    }

    @Override
    public StreamSession saveAndFlush(StreamSession session) {
        try {
            return jpa.saveAndFlush(session);
        } catch (OptimisticLockingFailureException conflict) {
            throw new StreamSessionConflictException(conflict);
        } catch (DataIntegrityViolationException violation) {
            if (VALID_SESSION_INDEX.equals(constraintName(violation))) {
                throw new StreamSessionConflictException(violation);
            }
            throw violation;
        }
    }

    @Override
    public Optional<StreamSession> findById(UUID id) {
        return jpa.findById(id);
    }

    @Override
    public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
        return jpa.findByBroadcastIdAndStatusIn(broadcastId, StreamSessionStatus.VALID);
    }

    @Override
    public List<StreamSession> findByBroadcastId(long broadcastId) {
        return jpa.findByBroadcastIdOrderByCreatedAtDesc(broadcastId);
    }

    @Override
    public Optional<StreamSession> findByCredentialHash(String credentialHash) {
        return jpa.findByCredentialHash(credentialHash);
    }

    @Override
    public List<StreamSession> findByConnectionId(String connectionId) {
        return jpa.findByConnectionId(connectionId);
    }

    @Override
    public List<StreamSession> findConnectedAfter(UUID after, int limit) {
        return jpa.findByStatusInAndIdGreaterThanOrderById(CONNECTED, after, Limit.of(limit));
    }

    @Override
    public List<StreamSession> findExpiredPreparingAfter(Instant now, UUID after, int limit) {
        return jpa.findByStatusAndCredentialExpiresAtLessThanEqualAndIdGreaterThanOrderById(
                StreamSessionStatus.PREPARING, now, after, Limit.of(limit));
    }

    private static String constraintName(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation.getConstraintName();
            }
        }
        return null;
    }
}
