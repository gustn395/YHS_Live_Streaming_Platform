-- 사용한 송출 세션 이력(BC-W09). 근거: BC-D059.
-- 이 방송에서 LIVE 전이(최초 시작·재연결)가 커밋돼 현재 세션이 된 적 있는 세션을 기록한다. 재연결은 이력에 없는 세션만 허용한다.
-- (broadcast_id, stream_session_id) 기본 키가 UNIQUE 역할을 한다. broadcasts는 같은 모듈의 테이블이라 FK를 둔다.
-- 방송은 논리 삭제만 하므로(BC-D029) 이력도 지우지 않는다(ON DELETE 동작 없음).

CREATE TABLE broadcast_stream_sessions (
    broadcast_id      BIGINT      NOT NULL REFERENCES broadcasts (id),
    stream_session_id UUID        NOT NULL,
    used_at           TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (broadcast_id, stream_session_id)
);

-- backfill: BC-W08까지 운영 코드에는 재연결 호출이 없고 현재 세션은 최초 시작에서만 정해지므로, 시작된 방송의 사용한 세션은 현재
-- 세션 하나뿐이다(BC-D059 (6), 2026-12-05 코드 확인). 사용 시각은 시작 시각이다. 도메인을 거치지 않은 수동 변경은 탐지하지 않는다.
INSERT INTO broadcast_stream_sessions (broadcast_id, stream_session_id, used_at)
SELECT id, active_stream_session_id, started_at
FROM broadcasts
WHERE active_stream_session_id IS NOT NULL;
