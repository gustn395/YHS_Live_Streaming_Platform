package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 방송 생성·상세·내 방송 조회(BC-W02). REST와 JSP(BC-W06)가 같이 쓴다. 소유자는 호출자가 인증 주체에서 꺼낸 memberId다(BC-D026).
 */
@Service
public class BroadcastService {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;

    private final BroadcastRepository broadcasts;
    private final StreamPathIdGenerator streamPathIds;
    private final MemberQueryApi members;

    BroadcastService(BroadcastRepository broadcasts, StreamPathIdGenerator streamPathIds, MemberQueryApi members) {
        this.broadcasts = broadcasts;
        this.streamPathIds = streamPathIds;
        this.members = members;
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
