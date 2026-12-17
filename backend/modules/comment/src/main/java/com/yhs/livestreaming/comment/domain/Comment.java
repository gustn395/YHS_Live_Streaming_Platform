package com.yhs.livestreaming.comment.domain;

import com.yhs.livestreaming.global.persistence.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 방송 댓글(docs/comment/module.md 5장). 스키마는 Flyway {@code V20261216_1__comment_create_comments.sql}이 원본이고 Hibernate는
 * 검증만 한다(ddl-auto=validate).
 *
 * <p>본문 규칙은 {@link CommentContent}(CM-D008)에 있다. 작성자 권한·방송 상태 판정은 app 계층이 한다. 삭제 시각은 호출자가 global
 * Clock에서 얻어 넘기고, DB(TIMESTAMPTZ) 정밀도에 맞춰 마이크로초로 잘라 둔다.
 */
@Entity
@Table(name = "comments")
public class Comment extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** broadcast 방송 ID 논리 참조(FK·JPA 연관 없음, CM-D001). */
    @Column(name = "broadcast_id", nullable = false, updatable = false)
    private Long broadcastId;

    /** member 회원 ID 논리 참조(FK·JPA 연관 없음, CM-D001). 서버 인증 정보로만 정한다(CM-D003). */
    @Column(name = "author_id", nullable = false, updatable = false)
    private Long authorId;

    @Column(name = "content", length = CommentContent.MAX_CODE_POINTS, nullable = false)
    private String content;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    /** 동시 수정 충돌 감지(낙관적 잠금, CM-D003). */
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Comment() {
    }

    public static Comment create(Long broadcastId, Long authorId, CommentContent content) {
        require(broadcastId, "broadcastId");
        require(authorId, "authorId");
        require(content, "content");
        Comment comment = new Comment();
        comment.broadcastId = broadcastId;
        comment.authorId = authorId;
        comment.content = content.value();
        return comment;
    }

    /**
     * 본문을 바꾼다. 삭제된 댓글은 바꿀 수 없다(CM-D003).
     *
     * @return 정규화한 본문이 달라 실제로 바뀌었으면 true(CM-D017 (3))
     */
    public boolean edit(CommentContent content) {
        require(content, "content");
        if (isDeleted()) {
            throw new IllegalStateException("deleted comment cannot be edited");
        }
        if (this.content.equals(content.value())) {
            return false;
        }
        this.content = content.value();
        return true;
    }

    /** 논리 삭제한다. 이미 삭제됐으면 최초 삭제 시각을 유지한다. 본문은 남긴다. */
    public void softDelete(Instant now) {
        require(now, "now");
        if (!isDeleted()) {
            deletedAt = now.truncatedTo(ChronoUnit.MICROS);
        }
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    private static void require(Object value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    public Long getId() {
        return id;
    }

    public Long getBroadcastId() {
        return broadcastId;
    }

    public Long getAuthorId() {
        return authorId;
    }

    public String getContent() {
        return content;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public long getVersion() {
        return version;
    }
}
