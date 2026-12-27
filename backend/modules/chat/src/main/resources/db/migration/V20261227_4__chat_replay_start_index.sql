-- 시각 기준 조회의 시작 위치 인덱스(RC-BE-09, CH-D082). 측정값과 채택 판단은 docs/chat/regression-log.md 5장에 있다.
-- ChatMessageJpaRepository.findVisibleIdsFrom이 방송의 메시지를 ID 순서로 훑으며 시각을 비교할 때 테이블을 덜 읽게 한다(VACUUM이 끝난 페이지는 읽지 않는다).
-- 그 쿼리의 조건이나 정렬을 바꾸면 이 인덱스도 함께 바꾼다(회귀 검증: ChatReplayStartIndexTest).
-- 기존 ix_chat_messages_broadcast_id_id는 지우지 않는다(CH-D082 (10)).
-- 일반 CREATE INDEX라 만드는 동안, 그리고 앞선 쓰기를 기다리는 동안에도 chat_messages 쓰기가 막힌다. 기존 인스턴스의 요청·쓰기가 끝난 뒤 새 앱을
-- 기동하는 것이 전제이고, 아래 상한은 그 전제가 어긋났을 때를 위한 안전장치다. 채팅 저장의 성공을 보장하지 않는다. 넘으면 새 앱의 기동이 실패하고
-- 인덱스는 남지 않는다. 수치 근거와 한계, 실패했을 때의 대응은 CH-D082 (11)~(13)에 있다.
-- SET LOCAL은 이 마이그레이션의 트랜잭션에만 적용된다(Flyway group=false 전제).
SET LOCAL lock_timeout = '1s';
SET LOCAL statement_timeout = '15s';
CREATE INDEX ix_chat_messages_replay_start ON chat_messages (broadcast_id, id) INCLUDE (created_at)
    WHERE deleted_at IS NULL;
