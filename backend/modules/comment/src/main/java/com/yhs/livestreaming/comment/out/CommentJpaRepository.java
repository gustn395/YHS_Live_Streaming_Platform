package com.yhs.livestreaming.comment.out;

import com.yhs.livestreaming.comment.domain.Comment;
import org.springframework.data.jpa.repository.JpaRepository;

interface CommentJpaRepository extends JpaRepository<Comment, Long> {
}
