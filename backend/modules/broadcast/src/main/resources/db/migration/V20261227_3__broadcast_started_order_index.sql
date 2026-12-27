-- 시작한 방송 조회 인덱스(RC-BE-02, BC-D083). 측정값과 채택 판단은 docs/broadcast/regression-log.md에 있다.
-- BroadcastInfoJpaRepository.findStarted의 조건과 정렬(started_at, id)에 맞춘 부분 인덱스라, 커서 위치부터 개수만큼만 읽고 정렬하지 않는다.
-- 그 쿼리의 조건이나 정렬을 바꾸면 이 인덱스도 함께 바꾼다(회귀 검증: BroadcastStartedOrderIndexTest).
CREATE INDEX ix_broadcasts_started_order ON broadcasts (started_at, id)
    WHERE deleted_at IS NULL AND started_at IS NOT NULL;
