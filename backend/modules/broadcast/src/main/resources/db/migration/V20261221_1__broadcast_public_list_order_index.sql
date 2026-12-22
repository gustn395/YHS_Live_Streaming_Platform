-- 공개 목록 정렬 인덱스(RF-04, BC-D078). 근거 수치·채택 판단의 원본은 docs/refactoring/decisions.md RF-D025 (3)이다.
-- 공개 목록·검색 쿼리(BroadcastJpaRepository PUBLIC_WHERE·PUBLIC_ORDER)의 WHERE와 ORDER BY에 그대로 맞춘 부분·표현식 인덱스다.
-- 플래너가 정렬 없이 앞에서부터 LIMIT만큼 읽을 수 있다. PUBLIC_WHERE·PUBLIC_ORDER를 바꾸면 이 인덱스도 함께 바꾼다
-- (회귀 검증: BroadcastPublicListOrderIndexTest).
CREATE INDEX ix_broadcasts_public_order ON broadcasts ((CASE WHEN status = 'LIVE' THEN 0 ELSE 1 END), started_at DESC, id DESC)
    WHERE deleted_at IS NULL AND status IN ('LIVE', 'INTERRUPTED');
