package com.yhs.livestreaming.comment.out;

import com.yhs.livestreaming.comment.domain.Comment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

interface CommentJpaRepository extends JpaRepository<Comment, Long> {

    Page<Comment> findByBroadcastIdAndDeletedAtIsNull(Long broadcastId, Pageable pageable);
}
