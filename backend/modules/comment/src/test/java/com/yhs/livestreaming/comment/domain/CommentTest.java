package com.yhs.livestreaming.comment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** CM-T001: 댓글 생성·본문 수정·논리 삭제(Domain). 저장·버전 충돌은 CommentRepositoryAdapterTest가 본다. */
class CommentTest {

    private static final Instant T0 = Instant.parse("2026-12-16T05:00:00.123456789Z");

    private static Comment comment() {
        return Comment.create(10L, 20L, CommentContent.of("처음"));
    }

    @Test
    void createsCommentThatIsNotDeleted() {
        Comment comment = comment();

        assertThat(comment.getBroadcastId()).isEqualTo(10L);
        assertThat(comment.getAuthorId()).isEqualTo(20L);
        assertThat(comment.getContent()).isEqualTo("처음");
        assertThat(comment.isDeleted()).isFalse();
        assertThat(comment.getDeletedAt()).isNull();
    }

    @Test
    void requiresBroadcastAuthorAndContent() {
        CommentContent content = CommentContent.of("a");

        assertThatThrownBy(() -> Comment.create(null, 20L, content)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Comment.create(10L, null, content)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Comment.create(10L, 20L, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void editsContent() {
        Comment comment = comment();

        assertThat(comment.edit(CommentContent.of("수정"))).isTrue();

        assertThat(comment.getContent()).isEqualTo("수정");
    }

    @Test
    void editWithTheSameNormalizedContentIsNotAChange() { // CM-T014, CM-D017 (3)
        Comment comment = comment();

        assertThat(comment.edit(CommentContent.of("  처음\r\n"))).isFalse();

        assertThat(comment.getContent()).isEqualTo("처음");
    }

    @Test
    void editRequiresContent() {
        assertThatThrownBy(() -> comment().edit(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void softDeleteKeepsContentAndRecordsTimeInMicroseconds() {
        Comment comment = comment();

        comment.softDelete(T0);

        assertThat(comment.isDeleted()).isTrue();
        assertThat(comment.getDeletedAt()).isEqualTo(Instant.parse("2026-12-16T05:00:00.123456Z"));
        assertThat(comment.getContent()).isEqualTo("처음");
    }

    @Test
    void repeatedSoftDeleteKeepsFirstDeletionTime() {
        Comment comment = comment();
        comment.softDelete(T0);

        comment.softDelete(T0.plusSeconds(60));

        assertThat(comment.getDeletedAt()).isEqualTo(Instant.parse("2026-12-16T05:00:00.123456Z"));
    }

    @Test
    void softDeleteRequiresTime() {
        assertThatThrownBy(() -> comment().softDelete(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deletedCommentCannotBeEdited() {
        Comment comment = comment();
        comment.softDelete(T0);

        assertThatThrownBy(() -> comment.edit(CommentContent.of("수정"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> comment.edit(CommentContent.of("처음"))).isInstanceOf(IllegalStateException.class);
        assertThat(comment.getContent()).isEqualTo("처음");
    }
}
