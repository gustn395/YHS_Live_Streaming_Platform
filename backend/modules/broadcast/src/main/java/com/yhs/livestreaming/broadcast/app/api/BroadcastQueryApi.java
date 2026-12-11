package com.yhs.livestreaming.broadcast.app.api;

import java.util.Optional;

/** 다른 모듈(Streaming·Chat·Donation 등)이 쓰는 방송 조회 공개 계약(BC-D015·BC-D051). 트랜잭션 안·밖 어디서든 부를 수 있다. */
public interface BroadcastQueryApi {

    /** 상태·소유 조회(BC-D056). 없거나 삭제된 방송은 비어 있다. */
    Optional<BroadcastStatusView> findStatus(long broadcastId);

    /**
     * 송출 경로 식별자로 상태·소유 조회(BC-D073). 없거나 삭제된 방송, 형식(소문자 hex 32자)에 맞지 않는 값은 비어 있다.
     * 조회만 하며 허용 판정은 호출자(Streaming)가 한다.
     */
    Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId);

    /**
     * 송출 허용 조회(BC-D055). 판정 순서는 없음(삭제 포함) → 소유자 → 회원 ACTIVE → 상태다. 결과는 상태 전이를 보장하지 않으며
     * 송출 확인 명령이 다시 판정한다.
     */
    PublishAllowance checkPublishAllowance(long broadcastId, long memberId);
}
