-- 방송별 댓글 목록 인덱스를 지우지 않은 댓글만 담는 부분 인덱스로 바꾼다(RF-08, CM-D027).
-- 근거 수치·채택 판단·배포 전제의 원본은 docs/refactoring/decisions.md RF-D030 (3)이다.
-- 목록과 전체 수 조회(CommentJpaRepository.findByBroadcastIdAndDeletedAtIsNull)의 조건·정렬과 같다. 삭제된 댓글까지 방송별로 찾는
-- 기능이 생기면 이 인덱스를 쓸 수 없으므로 그때 다시 정한다(회귀 검증: CommentListPlanTest, CommentSchemaTest).
-- 새 인덱스를 먼저 만들고 옛 인덱스를 지운다. Flyway가 한 트랜잭션으로 실행하므로 실패하면 둘 다 되돌아간다.
CREATE INDEX ix_comments_visible_broadcast_id_created_at_id ON comments (broadcast_id, created_at DESC, id DESC)
    WHERE deleted_at IS NULL;

DROP INDEX ix_comments_broadcast_id_created_at_id;
