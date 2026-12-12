package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;

/** 방송 저장소 포트(out 계층이 구현). 조회 메서드는 사용하는 Issue에서 더한다. */
public interface BroadcastRepository {

    /** 저장한다. 낡은 version이면 낙관적 잠금 예외가 난다(BC-D021). */
    Broadcast save(Broadcast broadcast);

    Optional<Broadcast> findById(Long id);

    /** 논리 삭제되지 않은 방송(BC-D026). */
    Optional<Broadcast> findActiveById(Long id);

    /** 송출 경로 식별자가 같은 논리 삭제되지 않은 방송(BC-D073). */
    Optional<Broadcast> findActiveByStreamPathId(String streamPathId);

    /**
     * 논리 삭제되지 않은 방송과 사용한 세션 이력을 한 SQL(같은 스냅샷)로 읽는다. 이력을 판정에 쓰는 생명주기 전이 명령용이다.
     * 이력이 없는 방송(READY)도 조회된다(PR #82 CodeRabbit 2차, BC-D052·BC-D059 (5)).
     */
    Optional<Broadcast> findActiveWithSessionsById(Long id);

    /** 소유자의 논리 삭제되지 않은 방송 한 페이지. createdAt 내림차순, 같으면 id 내림차순(BC-D025). */
    Page<Broadcast> findActiveByOwner(Long ownerId, int page, int size);

    /**
     * 공개 목록 한 페이지(BC-D031·BC-D032): 논리 삭제되지 않은 LIVE·INTERRUPTED, LIVE 먼저·startedAt·id 내림차순.
     * keyword가 null이면 검색하지 않고, 있으면 제목 부분 일치·대소문자 무시(와일드카드는 글자 그대로)다.
     */
    Page<Broadcast> findPublic(String keyword, int page, int size);

    /**
     * 마감이 {@code now} 이하인 논리 삭제되지 않은 INTERRUPTED 한 페이지(BC-D066 (3)·BC-D067). 마감 오름차순, 같으면 방송 ID 오름차순이다.
     * {@code after}가 있으면 그 행(마지막으로 읽은 행) 다음부터 읽는다(keyset). 없으면 첫 페이지다.
     */
    List<ExpiryTarget> findExpiredInterrupted(Instant now, ExpiryTarget after, int limit);

    List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids);

    List<ReconcileTarget> findLiveTargets();

    /** 논리 삭제되지 않은 LIVE를 방송 ID 순서로, {@code afterId}보다 큰 것부터 최대 {@code limit}개(BC-D075). */
    List<ReconcileTarget> findLiveAfter(long afterId, int limit);

    List<ReconcileTarget> findLiveAmong(Collection<Long> ids);
}
