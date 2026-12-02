package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.util.Optional;
import org.springframework.data.domain.Page;

/** 방송 저장소 포트(out 계층이 구현). 조회 메서드는 사용하는 Issue에서 더한다. */
public interface BroadcastRepository {

    /** 저장한다. 낡은 version이면 낙관적 잠금 예외가 난다(BC-D021). */
    Broadcast save(Broadcast broadcast);

    Optional<Broadcast> findById(Long id);

    /** 논리 삭제되지 않은 방송(BC-D026). */
    Optional<Broadcast> findActiveById(Long id);

    /** 소유자의 논리 삭제되지 않은 방송 한 페이지. createdAt 내림차순, 같으면 id 내림차순(BC-D025). */
    Page<Broadcast> findActiveByOwner(Long ownerId, int page, int size);
}
