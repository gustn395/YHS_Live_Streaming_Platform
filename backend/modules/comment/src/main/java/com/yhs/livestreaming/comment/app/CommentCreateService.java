package com.yhs.livestreaming.comment.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.CommentContent;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 댓글 작성(CM-W03). 작성자는 호출자가 인증 주체에서 꺼낸 memberId다.
 *
 * <p>예상 회원 일치 → 본문 → 회원 → 방송 순서로 판정하고 앞에서 거부되면 뒤를 조회하지 않는다. 회원·방송은 잠그지 않으며 기준은 확인 시점에 커밋된
 * 상태다. 확인 뒤 커밋된 방송 삭제·탈퇴·정지와 겹친 작성은 허용한다(CM-D010, CM-D011, CM-D024).
 */
@Service
public class CommentCreateService {

    private final CommentRepository comments;
    private final MemberQueryApi members;
    private final BroadcastQueryApi broadcasts;

    public CommentCreateService(CommentRepository comments, MemberQueryApi members, BroadcastQueryApi broadcasts) {
        this.comments = comments;
        this.members = members;
        this.broadcasts = broadcasts;
    }

    /**
     * 댓글을 저장하고 저장된 값을 돌려준다. 정상 반환은 커밋이 끝났다는 뜻이다. 회원 조회 장애는 회원 없음으로 바꾸지 않고 그대로 올린다.
     *
     * @param authorId 인증 주체의 memberId. 작성자는 이 값으로만 정한다
     * @param expectedMemberId 화면이 보여 준 회원의 memberId. authorId와 비교하는 데만 쓴다
     * @throws com.yhs.livestreaming.comment.domain.InvalidCommentContentException 본문이 입력 규칙(CM-D008)을 어겼을 때
     * @throws BusinessException 예상 회원 불일치(409), 회원 없음(401), ACTIVE가 아닌 회원(403), 없거나 삭제된 방송(404)
     */
    @Transactional
    public CommentDetail create(long broadcastId, long authorId, long expectedMemberId, String rawContent) {
        if (expectedMemberId != authorId) {
            throw new BusinessException(CommentErrorCode.EXPECTED_MEMBER_MISMATCH,
                    CommentErrorCode.EXPECTED_MEMBER_MISMATCH.detail());
        }
        CommentContent content = CommentContent.of(rawContent);
        MemberSummary author = activeAuthor(authorId);
        if (broadcasts.findStatus(broadcastId).isEmpty()) {
            throw new BusinessException(CommentErrorCode.BROADCAST_NOT_FOUND, CommentErrorCode.BROADCAST_NOT_FOUND.detail());
        }
        Comment stored = comments.append(Comment.create(broadcastId, authorId, content));
        return new CommentDetail(stored, author.nickname());
    }

    private MemberSummary activeAuthor(long authorId) {
        MemberSummary author = members.findById(authorId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHENTICATED, "인증이 필요합니다."));
        if (author.accountStatus() != MemberAccountStatus.ACTIVE) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "댓글을 쓸 수 없는 회원 상태입니다.");
        }
        return author;
    }
}
