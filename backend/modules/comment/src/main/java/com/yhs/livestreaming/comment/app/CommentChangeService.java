package com.yhs.livestreaming.comment.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.CommentContent;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글 수정·삭제(CM-W05). 요청한 회원은 호출자가 인증 주체에서 꺼낸 memberId다.
 *
 * <p>본문(수정만) → 회원 → 방송 → 댓글 존재·방송 일치 → 작성자 → 삭제 여부 순서로 판정하고 앞에서 거부되면 뒤를 조회하지 않는다(CM-D018).
 * 회원·방송은 잠그지 않으며 기준은 확인 시점에 커밋된 상태다. 확인 뒤 커밋된 방송 삭제·탈퇴·정지와 겹친 변경은 허용한다(CM-D019, CM-D020).
 *
 * <p>같은 댓글의 변경이 겹치면 진 쪽에서 낙관적 잠금 예외가 난다. 삭제는 메서드가 끝난 뒤 커밋할 때 나므로 여기서 잡지 않고 호출자가 응답으로
 * 바꾼다(CM-D017 (4)). 다시 시도하지 않는다.
 */
@Service
public class CommentChangeService {

    private final CommentRepository comments;
    private final MemberQueryApi members;
    private final BroadcastQueryApi broadcasts;
    private final Clock clock;

    public CommentChangeService(CommentRepository comments, MemberQueryApi members, BroadcastQueryApi broadcasts,
                                Clock clock) {
        this.comments = comments;
        this.members = members;
        this.broadcasts = broadcasts;
        this.clock = clock;
    }

    /**
     * 본문을 바꾸고 저장된 값을 돌려준다. 정규화한 본문이 같으면 UPDATE 없이 그대로 돌려준다. 정상 반환은 커밋이 끝났다는 뜻이다.
     *
     * @throws com.yhs.livestreaming.comment.domain.InvalidCommentContentException 본문이 입력 규칙(CM-D008)을 어겼을 때
     * @throws BusinessException 회원 없음(401), ACTIVE가 아니거나 작성자가 아닌 회원(403), 방송·댓글 없음이나 삭제된 댓글(404)
     * @throws org.springframework.dao.OptimisticLockingFailureException 다른 변경이 먼저 커밋됐을 때
     */
    @Transactional
    public CommentDetail edit(long broadcastId, long commentId, long memberId, String rawContent) {
        CommentContent content = CommentContent.of(rawContent);
        MemberSummary author = activeMember(memberId);
        Comment comment = ownComment(broadcastId, commentId, memberId);
        if (comment.isDeleted()) {
            throw notFound(CommentErrorCode.COMMENT_NOT_FOUND);
        }
        Comment stored = comment.edit(content) ? comments.update(comment) : comment;
        return new CommentDetail(stored, author.nickname());
    }

    /**
     * 논리 삭제한다. 이미 삭제된 댓글이면 아무것도 바꾸지 않고 끝난다. 정상 반환은 커밋이 끝났다는 뜻이다.
     *
     * @throws BusinessException 회원 없음(401), ACTIVE가 아니거나 작성자가 아닌 회원(403), 방송·댓글 없음(404)
     * @throws org.springframework.dao.OptimisticLockingFailureException 다른 변경이 먼저 커밋됐을 때
     */
    @Transactional
    public void delete(long broadcastId, long commentId, long memberId) {
        activeMember(memberId);
        ownComment(broadcastId, commentId, memberId).softDelete(clock.instant());
    }

    private MemberSummary activeMember(long memberId) {
        MemberSummary member = members.findById(memberId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHENTICATED, "인증이 필요합니다."));
        if (member.accountStatus() != MemberAccountStatus.ACTIVE) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "댓글을 변경할 수 없는 회원 상태입니다.");
        }
        return member;
    }

    /** 삭제 여부는 작성자만 알 수 있도록 작성자 판정까지만 하고 돌려준다. */
    private Comment ownComment(long broadcastId, long commentId, long memberId) {
        if (broadcasts.findStatus(broadcastId).isEmpty()) {
            throw notFound(CommentErrorCode.BROADCAST_NOT_FOUND);
        }
        Comment comment = comments.findById(commentId)
                .filter(found -> found.getBroadcastId() == broadcastId)
                .orElseThrow(() -> notFound(CommentErrorCode.COMMENT_NOT_FOUND));
        if (comment.getAuthorId() != memberId) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "댓글을 변경할 권한이 없습니다.");
        }
        return comment;
    }

    private static BusinessException notFound(CommentErrorCode error) {
        return new BusinessException(error, error.detail());
    }
}
