package com.yhs.livestreaming.comment.out;

import com.yhs.livestreaming.comment.app.CommentRepository;
import com.yhs.livestreaming.comment.domain.Comment;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link CommentRepository}의 JPA 구현. 낙관적 잠금 실패는 Spring의 {@code ObjectOptimisticLockingFailureException}으로 그대로 올린다. */
@Repository
public class CommentRepositoryAdapter implements CommentRepository {

    /** 지우지 않은 댓글만 담은 인덱스 {@code (broadcast_id, created_at DESC, id DESC)}와 같은 순서다(CM-D027). */
    private static final Sort LIST_ORDER = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private final CommentJpaRepository jpa;
    private final EntityManager entityManager;

    public CommentRepositoryAdapter(CommentJpaRepository jpa, EntityManager entityManager) {
        this.jpa = jpa;
        this.entityManager = entityManager;
    }

    @Override
    public Comment save(Comment comment) {
        return jpa.save(comment);
    }

    /**
     * INSERT를 먼저 내보낸 뒤 이 댓글만 DB에서 다시 읽는다. 감사 시각은 메모리에서 마이크로초보다 세밀할 수 있지만 TIMESTAMPTZ는
     * 마이크로초까지 저장한다. {@code findById}는 1차 캐시의 같은 객체를 돌려주므로 쓰지 않는다.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Comment append(Comment comment) {
        Comment saved = jpa.saveAndFlush(comment);
        entityManager.refresh(saved);
        return saved;
    }

    /** 관리 상태라 변경 감지로 충분하므로 save·merge를 부르지 않는다. 트랜잭션 밖에서 읽은 댓글은 합치지 않고 거부한다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Comment update(Comment comment) {
        if (!entityManager.contains(comment)) {
            throw new IllegalArgumentException("comment must be managed by the current transaction");
        }
        jpa.flush();
        entityManager.refresh(comment);
        return comment;
    }

    @Override
    public Optional<Comment> findById(Long id) {
        return jpa.findById(id);
    }

    @Override
    public Page<Comment> findVisibleByBroadcast(long broadcastId, int page, int size) {
        return jpa.findByBroadcastIdAndDeletedAtIsNull(broadcastId, PageRequest.of(page, size, LIST_ORDER));
    }
}
