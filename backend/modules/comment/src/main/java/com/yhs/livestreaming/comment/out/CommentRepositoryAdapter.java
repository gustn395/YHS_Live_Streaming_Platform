package com.yhs.livestreaming.comment.out;

import com.yhs.livestreaming.comment.app.CommentRepository;
import com.yhs.livestreaming.comment.domain.Comment;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link CommentRepository}의 JPA 구현. 낙관적 잠금 실패는 Spring의 {@code ObjectOptimisticLockingFailureException}으로 그대로 올린다. */
@Repository
public class CommentRepositoryAdapter implements CommentRepository {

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

    @Override
    public Optional<Comment> findById(Long id) {
        return jpa.findById(id);
    }
}
