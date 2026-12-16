package com.yhs.livestreaming.comment.app;

import com.yhs.livestreaming.comment.domain.Comment;
import java.util.Optional;
import org.springframework.data.domain.Page;

/** 댓글 저장소 포트(out 계층이 구현). */
public interface CommentRepository {

    /**
     * 저장한다. 새 댓글은 저장된 시각을 돌려주는 {@link #append}를 쓴다. 낡은 version이면 낙관적 잠금 예외가 난다(CM-D003). 같은 트랜잭션에서 읽어 바꾼 댓글은 이 호출이 아니라 flush·커밋 때
     * 예외가 나므로, 충돌을 처리하려면 트랜잭션 밖에서 받는다.
     */
    Comment save(Comment comment);

    /**
     * 새 댓글을 저장하고 저장소에 실제로 저장된 값(작성·수정 시각 포함)으로 돌려준다(CM-D012). 호출자의 쓰기 트랜잭션 안에서만 부르며,
     * 저장은 그 트랜잭션이 커밋돼야 확정된다.
     */
    Comment append(Comment comment);

    /**
     * 호출자의 쓰기 트랜잭션에서 읽어 바꾼 댓글의 변경을 바로 내보내고, 실제로 저장된 값(수정 시각 포함)으로 돌려준다(CM-D017 (2)). 저장은 그
     * 트랜잭션이 커밋돼야 확정된다. 다른 트랜잭션이 먼저 바꿨으면 이 호출에서 낙관적 잠금 예외가 난다.
     *
     * @param comment 같은 트랜잭션에서 {@link #findById}로 읽은 댓글. 트랜잭션 밖에서 읽은 댓글은 받지 않는다
     */
    Comment update(Comment comment);

    /** 논리 삭제된 댓글도 돌려준다. 없는 댓글과 삭제된 댓글을 호출자가 구분한다. */
    Optional<Comment> findById(Long id);

    /**
     * 방송의 논리 삭제되지 않은 댓글 한 페이지를 최신순(작성 시각 내림차순, 같으면 ID 내림차순)으로 돌려준다. 전체 수도 같은
     * 기준이다(CM-D014). 인자 범위는 호출자가 검증한다.
     */
    Page<Comment> findVisibleByBroadcast(long broadcastId, int page, int size);
}
