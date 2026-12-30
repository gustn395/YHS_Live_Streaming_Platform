-- recording 다시보기 공개 조회 스키마(RC-W08). 근거: RC-D080(목록 정렬·만료), RC-D081(종료 시각 저장과 채우기).
-- 새 열은 비울 수 있다. 이전 버전의 Backend가 이 열을 모르고 공개해도 실패하지 않는다.
-- 이전 버전이 공개한 행은 비어 있고, Backend가 기동한 뒤 Broadcast 공개 계약으로 채운다. 채우기 전에는 공개 조회에 나오지 않는다.

ALTER TABLE recordings
    -- 방송이 끝난 시각. 다시보기 만료의 기준이다. 확정된 뒤 바뀌지 않는다
    ADD COLUMN broadcast_ended_at TIMESTAMPTZ;

-- 공개 목록: 최근에 끝난 방송부터
CREATE INDEX ix_recordings_published ON recordings (broadcast_ended_at DESC, id DESC) WHERE status = 'PUBLISHED';

-- 종료 시각을 채울 공개 녹화
CREATE INDEX ix_recordings_unfilled ON recordings (id) WHERE status = 'PUBLISHED' AND broadcast_ended_at IS NULL;
