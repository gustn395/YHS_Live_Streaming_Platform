package com.yhs.livestreaming.comment.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.CommentContent;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Instant;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CM-T001: 저장소 Adapter. 실제 PostgreSQL에서 저장·재조회 왕복, 작성·수정 시각, 논리 삭제, 독립된 트랜잭션의 버전 충돌을 본다. 각
 * 트랜잭션이 커밋되도록 테스트 트랜잭션을 끈다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({CommentRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class CommentRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant DELETED_AT = Instant.parse("2026-12-16T05:00:00.123456Z");

    @Autowired
    private CommentRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM comments");
    }

    private Long save(String content) {
        return repository.save(Comment.create(10L, 20L, CommentContent.of(content))).getId();
    }

    private Comment find(Long id) {
        return repository.findById(id).orElseThrow();
    }

    /** 새 트랜잭션(별도 DB 연결)에서 댓글을 읽어 바꾸고 커밋한다. */
    private void inNewTransaction(Long id, Consumer<Comment> change) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> change.accept(find(id)));
    }

    private Integer backendPid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    @Test
    void savesAndReadsBack() {
        Comment found = find(save("첫 줄\n둘째 줄"));

        assertThat(found.getBroadcastId()).isEqualTo(10L);
        assertThat(found.getAuthorId()).isEqualTo(20L);
        assertThat(found.getContent()).isEqualTo("첫 줄\n둘째 줄");
        assertThat(found.getVersion()).isZero();
        assertThat(found.getDeletedAt()).isNull();
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isEqualTo(found.getCreatedAt());
    }

    @Test
    void findByUnknownIdIsEmpty() {
        assertThat(repository.findById(999_999L)).isEmpty();
    }

    @Test
    void storesMaximumLengthOfSupplementaryCharacters() { // 앱과 DB의 길이 단위가 같다(CM-D008 (4))
        String content = "😀".repeat(CommentContent.MAX_CODE_POINTS);

        assertThat(find(save(content)).getContent()).isEqualTo(content);
    }

    @Test
    void editUpdatesContentVersionAndUpdatedAtOnly() {
        Long id = save("처음");
        Comment before = find(id);

        inNewTransaction(id, comment -> comment.edit(CommentContent.of("수정")));

        Comment after = find(id);
        assertThat(after.getContent()).isEqualTo("수정");
        assertThat(after.getVersion()).isEqualTo(before.getVersion() + 1);
        assertThat(after.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(after.getUpdatedAt()).isAfter(before.getUpdatedAt());
    }

    @Test
    void softDeletedCommentKeepsRowAndIsStillFoundById() {
        Long id = save("처음");
        Instant updatedAtBefore = find(id).getUpdatedAt();

        inNewTransaction(id, comment -> comment.softDelete(DELETED_AT));

        Comment found = find(id);
        assertThat(found.isDeleted()).isTrue();
        assertThat(found.getDeletedAt()).isEqualTo(DELETED_AT);
        assertThat(found.getUpdatedAt()).isAfter(updatedAtBefore); // 논리 삭제도 UPDATE라 감사 시각이 바뀐다
        assertThat(found.getContent()).isEqualTo("처음");
    }

    @Test
    void laterCommitFailsWhenIndependentTransactionsReadTheSameVersion() {
        Long id = save("처음");
        TransactionTemplate later = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> later.executeWithoutResult(status -> {
            Comment stale = find(id);
            int laterPid = backendPid();
            inNewTransaction(id, comment -> {
                assertThat(backendPid()).isNotEqualTo(laterPid); // 서로 다른 DB 연결
                assertThat(comment).isNotSameAs(stale);
                assertThat(comment.getVersion()).isEqualTo(stale.getVersion()); // 같은 version을 읽었다
                comment.edit(CommentContent.of("먼저 커밋"));
            });
            stale.edit(CommentContent.of("나중 커밋"));
        })).isInstanceOf(ObjectOptimisticLockingFailureException.class);

        Comment survived = find(id);
        assertThat(survived.getContent()).isEqualTo("먼저 커밋");
        assertThat(survived.getVersion()).isEqualTo(1L);
    }
}
