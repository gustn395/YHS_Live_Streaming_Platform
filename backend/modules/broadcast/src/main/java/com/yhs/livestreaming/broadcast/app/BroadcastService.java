package com.yhs.livestreaming.broadcast.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.broadcast.domain.TransitionOutcome;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberStatusLockApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 방송 생성·조회·수정·삭제(BC-W02·W03)와 공개 목록(BC-W04). REST와 JSP(BC-W06)가 같이 쓴다. 소유자는 호출자가 인증 주체에서 꺼낸 memberId다.
 */
@Service
public class BroadcastService {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MAX_KEYWORD_LENGTH = 150;
    /** PostgreSQL lock_not_available(잠금 대기 시간 초과). */
    private static final String LOCK_NOT_AVAILABLE = "55P03";
    /** 생성의 공유 잠금 대기 초과(BC-D069). 오류 코드는 재사용하고 문구만 생성 상황에 맞춘다. */
    static final String CREATE_CONFLICT_DETAIL = "회원 상태 변경과 겹쳐 방송을 만들지 못했습니다. 잠시 뒤 다시 시도하세요.";

    private final BroadcastRepository broadcasts;
    private final StreamPathIdGenerator streamPathIds;
    private final MemberQueryApi members;
    private final MemberStatusLockApi memberLocks;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    BroadcastService(BroadcastRepository broadcasts, StreamPathIdGenerator streamPathIds, MemberQueryApi members,
                     MemberStatusLockApi memberLocks, Clock clock, ApplicationEventPublisher events) {
        this.broadcasts = broadcasts;
        this.streamPathIds = streamPathIds;
        this.members = members;
        this.memberLocks = memberLocks;
        this.clock = clock;
        this.events = events;
    }

    /** 수정 화면에 보일 자기 방송. 수정·삭제와 같은 삭제 제외 조회 → 소유권 판정이다(BC-D029, BC-D042 (1)). */
    @Transactional(readOnly = true)
    public Broadcast getOwned(long id, long ownerId) {
        return ownedBroadcast(id, ownerId);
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

    /**
     * READY 방송을 만든다. 저장 전에 소유자 회원 행을 공유 잠금으로 잡고 상태를 판정한다(BC-D068): ACTIVE가 아니면 403, 회원이
     * 없으면 500(BC-D027). 잠금은 이 트랜잭션이 끝날 때까지 유지되어 탈퇴·정지와 직렬화된다. 잠금 대기 초과(55P03)만 409로 바꾸고
     * 그 밖의 DB 오류는 그대로 둔다(BC-D069). 어느 경우든 예외로 트랜잭션 전체가 롤백된다.
     */
    @Transactional
    public BroadcastDetail create(long ownerId, String title, String description) {
        MemberAccountStatus ownerStatus = lockOwnerStatus(ownerId)
                .orElseThrow(() -> ownerNotFound("none", ownerId));
        if (ownerStatus != MemberAccountStatus.ACTIVE) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "방송을 만들 수 없는 회원 상태입니다.");
        }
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
        PageArgs args = PageArgs.of(page, size);
        return broadcasts.findActiveByOwner(ownerId, args.page(), args.size());
    }

    /**
     * 공개 목록 한 페이지(BC-D031~BC-D033). 검색어는 strip한 뒤 비면 검색하지 않는다. 닉네임은 페이지의 소유자 ID를 중복 없이
     * 한 번에 조회하고, 빈 페이지면 조회하지 않는다. 소유자를 찾지 못하면 상세와 같이 500이다(BC-D027).
     */
    @Transactional(readOnly = true)
    public Page<BroadcastDetail> findPublic(String keyword, Integer page, Integer size) {
        String normalized = normalizeKeyword(keyword);
        PageArgs args = PageArgs.of(page, size);
        Page<Broadcast> found = broadcasts.findPublic(normalized, args.page(), args.size());
        if (found.isEmpty()) {
            // 빈 페이지(마지막 페이지 뒤 포함)는 닉네임을 조회하지 않는다. 람다는 실행되지 않고 page·totalElements만 유지된다
            return found.map(b -> new BroadcastDetail(b, null));
        }
        Set<Long> ownerIds = found.stream().map(Broadcast::getOwnerId).collect(Collectors.toSet());
        Map<Long, String> nicknames = members.findAllByIds(ownerIds).stream()
                .collect(Collectors.toMap(MemberSummary::memberId, MemberSummary::nickname));
        return found.map(b -> {
            String nickname = nicknames.get(b.getOwnerId());
            if (nickname == null) {
                throw ownerNotFound(b.getId(), b.getOwnerId());
            }
            return new BroadcastDetail(b, nickname);
        });
    }

    /** 검색어 규칙(BC-D032): strip 뒤 비면 null, 1~150자(code point), Cc·Cf 불가. 위반은 400 COMMON_INVALID_INPUT이다. */
    private static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String stripped = keyword.strip();
        boolean forbidden = stripped.codePoints().anyMatch(cp -> {
            int type = Character.getType(cp);
            return type == Character.CONTROL || type == Character.FORMAT;
        });
        if (forbidden || stripped.codePointCount(0, stripped.length()) > MAX_KEYWORD_LENGTH) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                    "검색어는 1~" + MAX_KEYWORD_LENGTH + "자이고 제어 문자·보이지 않는 서식 문자를 쓸 수 없습니다.");
        }
        return stripped;
    }

    /** 페이지 인자(BC-D025·BC-D033): 없으면 0·20, page ≥ 0, size 1~100, page×size ≤ Integer.MAX_VALUE. */
    private record PageArgs(int page, int size) {

        static PageArgs of(Integer page, Integer size) {
            int pageNumber = page == null ? 0 : page;
            int pageSize = size == null ? DEFAULT_SIZE : size;
            if (pageNumber < 0 || pageSize < 1 || pageSize > MAX_SIZE
                    || (long) pageNumber * pageSize > Integer.MAX_VALUE) {
                throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                        "페이지 번호는 0 이상, 크기는 1~" + MAX_SIZE + "이고 번호×크기는 " + Integer.MAX_VALUE + " 이하여야 합니다.");
            }
            return new PageArgs(pageNumber, pageSize);
        }
    }

    /**
     * 공유 잠금 대기 초과(PostgreSQL 55P03)만 409로 바꾼다(BC-D069 (1)). {@link CannotAcquireLockException}에는 교착(40P01)·직렬화
     * 실패(40001)도 들어오므로 가장 깊은 원인의 SQLState로 고른다. 그 밖의 경우는 원래 예외를 그대로 던진다.
     */
    private Optional<MemberAccountStatus> lockOwnerStatus(long ownerId) {
        try {
            return memberLocks.lockStatusForShare(ownerId);
        } catch (CannotAcquireLockException e) {
            if (isLockWaitTimeout(e)) {
                throw new BusinessException(BroadcastErrorCode.BROADCAST_CHANGE_CONFLICT, CREATE_CONFLICT_DETAIL);
            }
            throw e;
        }
    }

    private static boolean isLockWaitTimeout(CannotAcquireLockException e) {
        return NestedExceptionUtils.getMostSpecificCause(e) instanceof SQLException sql
                && LOCK_NOT_AVAILABLE.equals(sql.getSQLState());
    }

    private BroadcastDetail withOwnerNickname(Broadcast broadcast) {
        MemberSummary owner = members.findById(broadcast.getOwnerId())
                .orElseThrow(() -> ownerNotFound(broadcast.getId(), broadcast.getOwnerId()));
        return new BroadcastDetail(broadcast, owner.nickname());
    }

    /** 소유자 없음 로그 형식(BC-D027)을 한 곳에서 만든다. 생성은 저장 전 판정이라 방송 ID가 "none"이다. */
    private static IllegalStateException ownerNotFound(Object broadcastId, long ownerId) {
        return new IllegalStateException("broadcast owner not found: broadcastId=" + broadcastId + ", ownerId=" + ownerId);
    }
}
