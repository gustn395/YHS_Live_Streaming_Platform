package com.yhs.livestreaming.comment.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공개 댓글 목록(CM-W04). 페이지 인자 → 방송 → 댓글 → 작성자 닉네임 순서로 처리하고 앞에서 거부되면 뒤를 조회하지 않는다. 비로그인으로 부를 수
 * 있다. 방송은 잠그지 않으며 확인 뒤 커밋된 방송 삭제와 겹친 조회는 허용한다(CM-D016).
 */
@Service
public class CommentListService {

    static final int DEFAULT_SIZE = 20;
    /** 회원 일괄 조회 한도({@link MemberQueryApi#MAX_BATCH_SIZE})와 같아 닉네임 조회가 한 번이다(CM-D015). */
    static final int MAX_SIZE = 100;

    private final CommentRepository comments;
    private final MemberQueryApi members;
    private final BroadcastQueryApi broadcasts;

    public CommentListService(CommentRepository comments, MemberQueryApi members, BroadcastQueryApi broadcasts) {
        this.comments = comments;
        this.members = members;
        this.broadcasts = broadcasts;
    }

    /**
     * 최신순 한 페이지. 목록과 전체 수는 서로 다른 시점의 값일 수 있다(CM-D014 (4)). 회원 조회 장애는 작성자 누락으로 바꾸지 않고 그대로 올린다.
     *
     * @param page 0 이상, 없으면 0
     * @param size 1~100, 없으면 20
     * @throws BusinessException 페이지 인자가 범위 밖(400), 없거나 삭제된 방송(404)
     * @throws IllegalStateException 작성자를 회원에서 찾지 못할 때(데이터 손상). 전역 예외 처리가 ERROR 로그와 500으로 바꾼다
     */
    @Transactional(readOnly = true)
    public Page<CommentDetail> list(long broadcastId, Integer page, Integer size) {
        PageArgs args = PageArgs.of(page, size);
        if (broadcasts.findStatus(broadcastId).isEmpty()) {
            throw new BusinessException(CommentErrorCode.BROADCAST_NOT_FOUND, CommentErrorCode.BROADCAST_NOT_FOUND.detail());
        }
        Page<Comment> found = comments.findVisibleByBroadcast(broadcastId, args.page(), args.size());
        Map<Long, String> nicknames = found.isEmpty() ? Map.of() : nicknamesOf(found);
        return found.map(comment -> toDetail(comment, nicknames));
    }

    private Map<Long, String> nicknamesOf(Page<Comment> found) {
        Set<Long> authorIds = found.stream().map(Comment::getAuthorId).collect(Collectors.toSet());
        return members.findAllByIds(authorIds).stream()
                .collect(Collectors.toMap(MemberSummary::memberId, MemberSummary::nickname));
    }

    private static CommentDetail toDetail(Comment comment, Map<Long, String> nicknames) {
        String nickname = nicknames.get(comment.getAuthorId());
        if (nickname == null) {
            throw new IllegalStateException("comment author not found: broadcastId=" + comment.getBroadcastId()
                    + ", authorId=" + comment.getAuthorId() + ", commentId=" + comment.getId());
        }
        return new CommentDetail(comment, nickname);
    }

    /** 페이지 인자(CM-D014): 없으면 0·20, page ≥ 0, size 1~100, page×size ≤ Integer.MAX_VALUE. */
    private record PageArgs(int page, int size) {

        static PageArgs of(Integer page, Integer size) {
            int pageNumber = page == null ? 0 : page;
            int pageSize = size == null ? DEFAULT_SIZE : size;
            // int로 곱하면 오버플로한 값이 한도 안으로 보일 수 있어 long으로 바꾼 뒤 곱한다
            if (pageNumber < 0 || pageSize < 1 || pageSize > MAX_SIZE
                    || (long) pageNumber * pageSize > Integer.MAX_VALUE) {
                throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                        "페이지 번호는 0 이상, 크기는 1~" + MAX_SIZE + "이고 번호×크기는 " + Integer.MAX_VALUE + " 이하여야 합니다.");
            }
            return new PageArgs(pageNumber, pageSize);
        }
    }
}
