package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.TransitionOutcome;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 방송 생성·조회·수정·삭제(BC-W02·W03). REST와 JSP(BC-W06)가 같이 쓴다. 소유자는 호출자가 인증 주체에서 꺼낸 memberId다.
 */
@Service
public class BroadcastService {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;

    private final BroadcastRepository broadcasts;
    private final StreamPathIdGenerator streamPathIds;
    private final MemberQueryApi members;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    BroadcastService(BroadcastRepository broadcasts, StreamPathIdGenerator streamPathIds, MemberQueryApi members,
                     Clock clock, ApplicationEventPublisher events) {
        this.broadcasts = broadcasts;
        this.streamPathIds = streamPathIds;
        this.members = members;
        this.clock = clock;
        this.events = events;
    }

    /** 삭제 제외 조회 → 소유권 판정 뒤 제목·설명을 변경한다(BC-D028·D029). */
    @Transactional
    public void update(long id, long ownerId, String title, String description) {
        ownedBroadcast(id, ownerId).updateDetails(title, description);
    }

    /**
     * 삭제 제외 조회 → 소유권 → 상태 순서로 판정한다. 저장은 JPA Dirty Checking에 맡긴다(BC-D029).
     * 이벤트는 이 트랜잭션 안에서 발행하고 소비자는 AFTER_COMMIT으로 구독한다(G-D019).
     */
    @Transactional
    public void delete(long id, long ownerId) {
        Broadcast broadcast = ownedBroadcast(id, ownerId);
        TransitionOutcome outcome = broadcast.softDelete(Instant.now(clock));
        if (outcome == TransitionOutcome.REJECTED) {
            throw new BusinessException(BroadcastErrorCode.BROADCAST_DELETE_NOT_ALLOWED,
                    BroadcastErrorCode.BROADCAST_DELETE_NOT_ALLOWED.detail());
        }
        if (outcome == TransitionOutcome.CHANGED) {
            events.publishEvent(new BroadcastDeletedEvent(UUID.randomUUID(), broadcast.getId(),
                    broadcast.getOwnerId(), broadcast.getActiveStreamSessionId(), broadcast.getDeletedAt()));
        }
    }

    private Broadcast ownedBroadcast(long id, long ownerId) {
        Broadcast broadcast = broadcasts.findActiveById(id).orElseThrow(() -> new BusinessException(
                BroadcastErrorCode.BROADCAST_NOT_FOUND, BroadcastErrorCode.BROADCAST_NOT_FOUND.detail()));
        if (broadcast.getOwnerId() != ownerId) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "방송을 변경할 권한이 없습니다.");
        }
        return broadcast;
    }

    /** READY 방송을 만든다. 소유자 닉네임을 찾지 못하면 예외로 트랜잭션 전체가 롤백된다(BC-D027). */
    @Transactional
    public BroadcastDetail create(long ownerId, String title, String description) {
        Broadcast saved = broadcasts.save(Broadcast.create(ownerId, title, description, streamPathIds.generate()));
        return withOwnerNickname(saved);
    }

    /** 공개 상세. 없거나 논리 삭제된 방송은 404다(BC-D026). */
    @Transactional(readOnly = true)
    public BroadcastDetail getDetail(long id) {
        Broadcast broadcast = broadcasts.findActiveById(id).orElseThrow(() -> new BusinessException(
                BroadcastErrorCode.BROADCAST_NOT_FOUND, BroadcastErrorCode.BROADCAST_NOT_FOUND.detail()));
        return withOwnerNickname(broadcast);
    }

    /** 내 방송 한 페이지(BC-D025). page·size가 없으면 0·20이다. */
    @Transactional(readOnly = true)
    public Page<Broadcast> findMine(long ownerId, Integer page, Integer size) {
        int pageNumber = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageNumber < 0 || pageSize < 1 || pageSize > MAX_SIZE || (long) pageNumber * pageSize > Integer.MAX_VALUE) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                    "페이지 번호는 0 이상, 크기는 1~" + MAX_SIZE + "이고 번호×크기는 " + Integer.MAX_VALUE + " 이하여야 합니다.");
        }
        return broadcasts.findActiveByOwner(ownerId, pageNumber, pageSize);
    }

    private BroadcastDetail withOwnerNickname(Broadcast broadcast) {
        MemberSummary owner = members.findById(broadcast.getOwnerId()).orElseThrow(() -> new IllegalStateException(
                "broadcast owner not found: broadcastId=" + broadcast.getId() + ", ownerId=" + broadcast.getOwnerId()));
        return new BroadcastDetail(broadcast, owner.nickname());
    }
}
