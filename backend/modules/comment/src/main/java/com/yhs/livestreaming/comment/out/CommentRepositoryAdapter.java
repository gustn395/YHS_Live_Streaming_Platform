package com.yhs.livestreaming.comment.out;

import com.yhs.livestreaming.comment.app.CommentRepository;
import com.yhs.livestreaming.comment.domain.Comment;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** {@link CommentRepository}의 JPA 구현. 낙관적 잠금 실패는 Spring의 {@code ObjectOptimisticLockingFailureException}으로 그대로 올린다. */
@Repository
public class CommentRepositoryAdapter implements CommentRepository {

    private final CommentJpaRepository jpa;

    public CommentRepositoryAdapter(CommentJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public Comment save(Comment comment) {
        return jpa.save(comment);
    }

    @Override
    public Optional<Comment> findById(Long id) {
        return jpa.findById(id);
    }
}
