-- recording 대사·재시도·정리 스키마(RC-W07). 근거: RC-D058~RC-D066.
-- 새 열은 모두 비울 수 있거나 기본값이 있고, 새 열과 상태를 묶는 제약은 이전 버전의 Backend가 상태를 바꿔도 깨지지 않는 것만 둔다.
-- 이전 버전은 강제로 정한 경계를 모른다. 되돌리기 전에 할 일은 docs/recording/PROGRESS.md 3.9에 있다.

ALTER TABLE recordings
    -- 실패와 고착을 합친 횟수와 다음 재시도 시각(RC-D059). 다음 시각은 상태가 FAILED일 때만 뜻이 있다
    ADD COLUMN failure_count     INTEGER     NOT NULL DEFAULT 0,
    ADD COLUMN next_retry_at     TIMESTAMPTZ,
    -- 증명하지 못한 채 끝낸 경계. 이 표시가 있으면 중지 뒤에 등록된 파일을 초과로 보지 않고 남긴다(RC-D061, RC-D066 (1))
    ADD COLUMN boundary_forced   BOOLEAN     NOT NULL DEFAULT false,
    -- 영상을 검사하지 않고 수집 단계에서 정한 보류 사유. 중지 설정까지 정리한 뒤에 상태가 WITHHELD가 된다
    ADD COLUMN ingest_hold       VARCHAR(20),
    -- 폴더를 정상으로 읽고 등록된 원본이 없음을 이어서 확인한 시간의 합(RC-D066 (4))
    ADD COLUMN source_missing_ms BIGINT      NOT NULL DEFAULT 0,
    -- 공개를 내린 시각(RC-D062). 공개한 시각은 그대로 둔다
    ADD COLUMN withdrawn_at      TIMESTAMPTZ,
    ADD CONSTRAINT ck_recordings_recovery CHECK (failure_count >= 0 AND source_missing_ms >= 0),
    ADD CONSTRAINT ck_recordings_boundary_forced CHECK (NOT boundary_forced OR boundary_state <> 'NOT_REQUESTED'),
    ADD CONSTRAINT ck_recordings_ingest_hold CHECK (ingest_hold IN ('BOUNDARY_UNKNOWN', 'LOST')),
    ADD CONSTRAINT ck_recordings_withdrawn CHECK (withdrawn_at IS NULL OR published_at IS NOT NULL),
    DROP CONSTRAINT ck_recordings_published,
    ADD CONSTRAINT ck_recordings_published CHECK (
        (published_at IS NOT NULL) = (status = 'PUBLISHED' OR withdrawn_at IS NOT NULL)),
    -- 확실한 파일이 없어 보류한 녹화만 경계 미확정인 채로 수집을 끝낸다
    DROP CONSTRAINT ck_recordings_ingest_finished,
    ADD CONSTRAINT ck_recordings_ingest_finished CHECK (
        ingest_finished_at IS NULL OR boundary_state <> 'UNDETERMINED'
        OR ingest_hold IS NOT DISTINCT FROM 'BOUNDARY_UNKNOWN'),
    DROP CONSTRAINT ck_recordings_hold_reason,
    ADD CONSTRAINT ck_recordings_hold_reason CHECK (
        (status = 'WITHHELD' AND hold_reason IS NOT NULL
            AND hold_reason IN ('LOST', 'UNDETERMINED', 'UNSUPPORTED_TRACKS', 'BOUNDARY_UNKNOWN'))
        OR (status <> 'WITHHELD' AND hold_reason IS NULL)),
    DROP CONSTRAINT ck_recordings_failed,
    ADD CONSTRAINT ck_recordings_failed CHECK (
        (status = 'FAILED' AND failed_stage IS NOT NULL
            AND failed_stage IN ('INSPECT', 'MERGE', 'VERIFY', 'CONFIRM', 'UPLOAD', 'INTERRUPTED')
            AND failed_elapsed_ms IS NOT NULL AND failed_elapsed_ms >= 0)
        OR (status <> 'FAILED' AND failed_stage IS NULL AND failed_elapsed_ms IS NULL));

-- 무효가 된 결과도 입력이 다시 마감되면 처리한다(RC-D060 (1))
DROP INDEX ix_recordings_processable;
CREATE INDEX ix_recordings_processable ON recordings (ingest_finished_at, id)
    WHERE status = 'RECORDING' AND ingest_finished_at IS NOT NULL;
-- 회수할 작업과 재시도할 실패
CREATE INDEX ix_recordings_recoverable ON recordings (status, next_retry_at) WHERE status IN ('PROCESSING', 'FAILED');
-- 녹화 폴더와 녹화를 잇는다
CREATE INDEX ix_recordings_stream_path_id ON recordings (stream_path_id);

ALTER TABLE recording_segments
    -- 공개한 뒤 늦게 온 파일의 유실 판정을 마친 시각(RC-D062). 파일이 바뀌면 비운다
    ADD COLUMN late_checked_at TIMESTAMPTZ;

ALTER TABLE recording_results
    -- 공개한 객체가 Storage에 없음을 확인한 시각(RC-D064 (4)). 다시 보이면 비운다
    ADD COLUMN object_missing_at TIMESTAMPTZ;

-- 녹화를 만들지 못한 방송. 방송마다 한 행이다(RC-D058 (3)·(4)). broadcast_id는 broadcast 데이터의 논리 참조다
CREATE TABLE recording_reconciliations (
    broadcast_id    BIGINT      PRIMARY KEY,
    reason          VARCHAR(20) NOT NULL,
    attempts        INTEGER     NOT NULL,
    first_failed_at TIMESTAMPTZ NOT NULL,
    last_checked_at TIMESTAMPTZ NOT NULL,
    resolved_at     TIMESTAMPTZ,
    CONSTRAINT ck_recording_reconciliations_reason CHECK (reason IN ('NO_FILE', 'UNREADABLE')),
    CONSTRAINT ck_recording_reconciliations_attempts CHECK (attempts > 0)
);

-- 방송도 녹화도 찾을 수 없는 녹화 폴더(RC-D063 (3)). 파일은 자동으로 지우지 않는다
CREATE TABLE recording_unmatched_folders (
    stream_path_id VARCHAR(32) PRIMARY KEY,
    file_count     INTEGER     NOT NULL,
    total_bytes    BIGINT      NOT NULL,
    first_seen_at  TIMESTAMPTZ NOT NULL,
    last_seen_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_recording_unmatched_folders_path CHECK (stream_path_id ~ '^[0-9a-f]{32}$'),
    CONSTRAINT ck_recording_unmatched_folders_size CHECK (file_count > 0 AND total_bytes >= 0)
);

-- 이 환경이 올리려 한 객체의 장부(RC-D064 (1)). 업로드하기 전에 적는다. 용량 계산에는 쓰지 않는다
CREATE TABLE recording_objects (
    object_key   VARCHAR(255) PRIMARY KEY,
    recording_id BIGINT       NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    deleted_at   TIMESTAMPTZ,
    CONSTRAINT fk_recording_objects_recording FOREIGN KEY (recording_id) REFERENCES recordings (id),
    CONSTRAINT ck_recording_objects_key CHECK (object_key ~ '^recordings/[0-9a-f]{32}/[0-9a-f-]{36}\.mp4$')
);
