package com.yhs.livestreaming.comment.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.comment.domain.Comment;
import com.yhs.livestreaming.comment.domain.CommentContent;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * CM-T001, CM-T009~T011(목록), CM-T014·T017·T020(수정·삭제): 저장소 Adapter. 실제 PostgreSQL에서 저장·재조회 왕복, 작성·수정 시각, 논리 삭제, 독립된 트랜잭션의 버전 충돌을 본다. 각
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

    @Autowired
    private AuditingHandler auditing;

    @Autowired
    private EntityManager entityManager;

    @AfterEach
    void cleanUp() {
        auditing.setDateTimeProvider(null); // 기본 공급자로 되돌린다
        jdbc.update("DELETE FROM comments");
    }

    private Long save(String content) {
        return repository.save(Comment.create(10L, 20L, CommentContent.of(content))).getId();
    }

    private Comment append(String content) {
        return new TransactionTemplate(transactionManager).execute(
                status -> repository.append(Comment.create(10L, 20L, CommentContent.of(content))));
    }

    private Instant storedInstant(String column, Long id) {
        return jdbc.queryForObject("SELECT " + column + " FROM comments WHERE id = ?", OffsetDateTime.class, id).toInstant();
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
    void appendReturnsTheStoredTimesNotTheInMemoryOnes() { // CM-T003, CM-D012 (2)
        Instant finerThanMicros = Instant.parse("2026-12-16T05:00:00.123456789Z"); // TIMESTAMPTZ는 마이크로초까지다
        auditing.setDateTimeProvider(() -> Optional.of(finerThanMicros));

        Comment appended = append("본문");

        assertThat(appended.getCreatedAt()).isEqualTo(storedInstant("created_at", appended.getId()));
        assertThat(appended.getUpdatedAt()).isEqualTo(storedInstant("updated_at", appended.getId()));
        assertThat(appended.getCreatedAt()).isNotEqualTo(finerThanMicros);
        assertThat(appended.getContent()).isEqualTo("본문");
        assertThat(appended.getVersion()).isZero();
    }

    @Test
    void appendKeepsOtherEntitiesManaged() { // 영속성 컨텍스트 전체를 비우지 않는다
        Long other = save("다른 댓글");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Comment managed = find(other);
            repository.append(Comment.create(10L, 20L, CommentContent.of("본문")));
            assertThat(entityManager.contains(managed)).isTrue();
        });
    }

    @Test
    void appendRequiresTheCallersTransaction() {
        assertThatThrownBy(() -> repository.append(Comment.create(10L, 20L, CommentContent.of("본문"))))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM comments", Integer.class)).isZero();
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

    @Test
    void updateReturnsTheStoredTimesNotTheInMemoryOnes() { // CM-T014, CM-D017 (2)
        Long id = save("처음");
        Instant finerThanMicros = Instant.parse("2026-12-17T05:00:00.123456789Z");
        auditing.setDateTimeProvider(() -> Optional.of(finerThanMicros));

        Comment updated = new TransactionTemplate(transactionManager).execute(status -> {
            Comment managed = find(id);
            managed.edit(CommentContent.of("수정"));
            return repository.update(managed);
        });

        assertThat(updated.getContent()).isEqualTo("수정");
        assertThat(updated.getVersion()).isEqualTo(1L);
        assertThat(updated.getUpdatedAt()).isEqualTo(storedInstant("updated_at", id)).isNotEqualTo(finerThanMicros);
        assertThat(updated.getCreatedAt()).isEqualTo(storedInstant("created_at", id));
    }

    @Test
    void updateRequiresTheCallersTransaction() {
        Comment detached = find(save("처음"));
        detached.edit(CommentContent.of("수정"));

        assertThatThrownBy(() -> repository.update(detached)).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(find(detached.getId()).getContent()).isEqualTo("처음");
    }

    @Test
    void updateDoesNotMergeADetachedComment() {
        Comment detached = find(save("처음"));
        detached.edit(CommentContent.of("수정"));

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> repository.update(detached)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("managed");
        assertThat(find(detached.getId()).getContent()).isEqualTo("처음");
    }

    /** 커밋 전 flush에서 전달되는 예외 타입. 커밋 때의 타입은 {@link #laterCommitFailsWhenIndependentTransactionsReadTheSameVersion}. */
    @Test
    void updateFailsAtFlushWhenAnotherTransactionChangedTheSameVersion() { // CM-T017, CM-D017 (4)
        Long id = save("처음");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Comment stale = find(id);
            inNewTransaction(id, comment -> comment.edit(CommentContent.of("먼저 커밋")));
            stale.edit(CommentContent.of("나중 수정"));

            assertThatThrownBy(() -> repository.update(stale)).isInstanceOf(ObjectOptimisticLockingFailureException.class);
            status.setRollbackOnly();
        });

        assertThat(find(id).getContent()).isEqualTo("먼저 커밋");
    }

    /** PostgreSQL은 UPDATE마다 행의 xmin을 바꾼다. 그대로면 UPDATE가 없었다. */
    @Test
    void sameContentAndRepeatedDeletionDoNotIssueAnUpdate() { // CM-T014, CM-T020
        Long id = save("처음");
        String untouched = rowVersion(id);
        inNewTransaction(id, comment -> comment.edit(CommentContent.of(" 처음 ")));
        assertThat(rowVersion(id)).isEqualTo(untouched);

        inNewTransaction(id, comment -> comment.softDelete(DELETED_AT));
        String deleted = rowVersion(id);
        assertThat(deleted).isNotEqualTo(untouched); // 장치 확인: 실제 UPDATE는 xmin을 바꾼다
        inNewTransaction(id, comment -> comment.softDelete(DELETED_AT.plusSeconds(60)));
        assertThat(rowVersion(id)).isEqualTo(deleted);
    }

    private String rowVersion(Long id) {
        return jdbc.queryForObject("SELECT xmin::text FROM comments WHERE id = ?", String.class, id);
    }

    private Long insert(long broadcastId, String createdAt, boolean deleted) {
        return jdbc.queryForObject("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, "
                + "updated_at, deleted_at) VALUES (?, 20, '본문', 0, ?::timestamptz, ?::timestamptz, "
                + "CASE WHEN ? THEN now() END) RETURNING id", Long.class, broadcastId, createdAt, createdAt, deleted);
    }

    private static List<Long> idsOf(Page<Comment> page) {
        return page.getContent().stream().map(Comment::getId).toList();
    }

    @Test
    void listsNewestFirstAndHigherIdFirstAtTheSameTime() { // CM-T010
        Long newest = insert(10, "2026-12-16T03:00:00Z", false); // ID는 가장 작지만 가장 최신이다
        Long tiedLow = insert(10, "2026-12-16T02:00:00Z", false);
        Long tiedHigh = insert(10, "2026-12-16T02:00:00Z", false);
        Long oldest = insert(10, "2026-12-16T01:00:00Z", false);

        assertThat(idsOf(repository.findVisibleByBroadcast(10L, 0, 3))).containsExactly(newest, tiedHigh, tiedLow);
        assertThat(idsOf(repository.findVisibleByBroadcast(10L, 1, 3))).containsExactly(oldest);
    }

    @Test
    void listAndTotalExcludeDeletedCommentsAndOtherBroadcasts() { // CM-T009, CM-T011
        insert(10, "2026-12-16T01:00:00Z", false);
        Long second = insert(10, "2026-12-16T02:00:00Z", false);
        Long third = insert(10, "2026-12-16T03:00:00Z", false);
        insert(10, "2026-12-16T04:00:00Z", true);
        insert(11, "2026-12-16T05:00:00Z", false);

        Page<Comment> page = repository.findVisibleByBroadcast(10L, 0, 2); // 가득 찬 페이지라 COUNT가 실행된다

        assertThat(idsOf(page)).containsExactly(third, second);
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getTotalPages()).isEqualTo(2);
    }

    @Test
    void pageAfterTheLastIsEmptyWithTheRealTotal() { // CM-T010
        insert(10, "2026-12-16T01:00:00Z", false);

        Page<Comment> page = repository.findVisibleByBroadcast(10L, 21_474_836, 100); // 허용하는 가장 큰 page×size

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isOne();
    }
}
