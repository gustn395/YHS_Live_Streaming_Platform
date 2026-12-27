-- 시작한 방송 조회 인덱스(RC-BE-02, BC-D083). 측정값과 채택 판단은 docs/broadcast/regression-log.md에 있다.
-- BroadcastInfoJpaRepository.findStarted의 조건과 정렬(started_at, id)에 맞춘 부분 인덱스라, 커서 위치부터 개수만큼만 읽고 정렬하지 않는다.
-- 그 쿼리의 조건이나 정렬을 바꾸면 이 인덱스도 함께 바꾼다(회귀 검증: BroadcastStartedOrderIndexTest).
-- 일반 CREATE INDEX라 만드는 동안, 그리고 앞선 쓰기를 기다리는 동안에도 broadcasts 쓰기가 막힌다. 기존 인스턴스의 요청·쓰기가 끝난 뒤 새 앱을
-- 기동하는 것이 전제이고, 아래 상한은 그 전제가 어긋났을 때를 위한 안전장치다. 넘으면 새 앱의 기동이 실패하고 인덱스는 남지 않는다.
-- 수치 근거와 실패했을 때의 대응은 BC-D084에 있다. SET LOCAL은 이 마이그레이션의 트랜잭션에만 적용된다(Flyway group=false 전제).
SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '10s';
CREATE INDEX ix_broadcasts_started_order ON broadcasts (started_at, id)
    WHERE deleted_at IS NULL AND started_at IS NOT NULL;
