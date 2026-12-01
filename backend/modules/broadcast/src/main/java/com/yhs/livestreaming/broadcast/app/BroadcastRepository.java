package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import java.util.Optional;

/** 방송 저장소 포트(out 계층이 구현). 조회 메서드는 사용하는 Issue에서 더한다. */
public interface BroadcastRepository {

    /** 저장한다. 낡은 version이면 낙관적 잠금 예외가 난다(BC-D021). */
    Broadcast save(Broadcast broadcast);

    Optional<Broadcast> findById(Long id);
}
