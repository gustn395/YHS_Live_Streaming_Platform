package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.streaming.domain.StreamSession;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 송출 세션 저장소 포트(out 계층이 구현). 해시 조회는 자격증명 저장 구조의 일부(ST-T003 ST-W07 몫)로 둔다. 그 밖의 조회 메서드는 사용하는
 * Issue에서 더한다.
 */
public interface StreamSessionRepository {

    /** 저장한다. 낡은 version이면 낙관적 잠금 예외가 난다. */
    StreamSession save(StreamSession session);

    /**
     * 저장하고 바로 SQL을 실행한다. 제약·잠금 위반은 이 호출에서 예외가 된다(ST-D012 UPDATE→INSERT 순서). 예상된 경쟁(낙관적 잠금
     * 충돌, 방송의 유효 세션 중복)은 {@link StreamSessionConflictException}, 그 밖의 위반은 Spring 데이터 접근 예외 그대로다.
     */
    StreamSession saveAndFlush(StreamSession session);

    Optional<StreamSession> findById(UUID id);

    /** 방송의 유효 세션(끝나지 않은 상태, ST-D012). 부분 UNIQUE 때문에 많아야 하나다. */
    Optional<StreamSession> findValidByBroadcastId(long broadcastId);

    /** 방송의 모든 송출 세션(끝난 세션 포함), 최근에 만든 순서(ST-D037). */
    List<StreamSession> findByBroadcastId(long broadcastId);

    /** 자격증명 해시(SHA-256 소문자 hex)로 찾는다(ST-D014). 해시 변환은 호출자가 한다. */
    Optional<StreamSession> findByCredentialHash(String credentialHash);

    /** MediaMTX 연결 식별자(소문자 정규 UUID)로 찾는다. DB 유일 제약이 없으므로 모두 돌려주고 유일성은 호출자가 확인한다. */
    List<StreamSession> findByConnectionId(String connectionId);

    /** 연결 식별자가 있는 CONNECTING·ACTIVE·STOPPING을 ID 순서로, {@code after}보다 뒤부터 최대 {@code limit}개(ST-D040). */
    List<StreamSession> findConnectedAfter(UUID after, int limit);

    /** 자격증명이 {@code now}에 만료된 PREPARING을 ID 순서로, {@code after}보다 뒤부터 최대 {@code limit}개(ST-D039 (4)). */
    List<StreamSession> findExpiredPreparingAfter(Instant now, UUID after, int limit);
}
