-- recording 업로드·공개·로컬 정리 스키마(RC-W06). 근거: RC-D051(공개), RC-D052(해시·객체), RC-D054(정리·늦은 파일), RC-D055(전체 용량).
-- 새 열은 모두 비울 수 있거나 기본값이 있다. 이전 버전의 Backend가 이 열을 모르고 넣어도 실패하지 않는다.
-- 이전 버전은 새 상태·단계·이유를 읽지 못한다. 되돌리기 전에 할 일은 docs/recording/PROGRESS.md 3.7에 있다.

ALTER TABLE recordings
    -- 업로드 확인과 메타데이터 저장까지 끝난 시각. 처리가 완료된 시각이다
    ADD COLUMN published_at TIMESTAMPTZ,
    DROP CONSTRAINT ck_recordings_status,
    ADD CONSTRAINT ck_recordings_status CHECK (
        status IN ('RECORDING', 'UNAVAILABLE', 'PROCESSING', 'PROCESSED', 'WITHHELD', 'FAILED', 'PUBLISHED')),
    ADD CONSTRAINT ck_recordings_published CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL)),
    DROP CONSTRAINT ck_recordings_failed,
    ADD CONSTRAINT ck_recordings_failed CHECK (
        (status = 'FAILED' AND failed_stage IS NOT NULL
            AND failed_stage IN ('INSPECT', 'MERGE', 'VERIFY', 'CONFIRM', 'UPLOAD')
            AND failed_elapsed_ms IS NOT NULL AND failed_elapsed_ms >= 0)
        OR (status <> 'FAILED' AND failed_stage IS NULL AND failed_elapsed_ms IS NULL)),
    DROP CONSTRAINT ck_recordings_stop_reason,
    ADD CONSTRAINT ck_recordings_stop_reason CHECK (
        stop_reason IN ('DURATION_LIMIT', 'SIZE_LIMIT', 'DISK_LOW', 'DISK_UNKNOWN', 'UNSUPPORTED_CODEC',
            'STORAGE_LIMIT')),
    DROP CONSTRAINT ck_recordings_not_admitted,
    ADD CONSTRAINT ck_recordings_not_admitted CHECK (
        admitted OR (boundary_state IN ('NONE', 'UNDETERMINED')
            AND stop_reason IN ('DISK_LOW', 'DISK_UNKNOWN', 'STORAGE_LIMIT')));

-- 업로드를 기다리는 녹화. 오래된 것부터 읽는다
CREATE INDEX ix_recordings_uploadable ON recordings (ingest_finished_at, id) WHERE status = 'PROCESSED';

ALTER TABLE recording_segments
    -- 공개한 뒤에 DB에 처음 등록됐는지. 녹화 행을 잠근 채 정하므로 시계와 관계없고, 바뀌지 않는다
    ADD COLUMN registered_after_publish BOOLEAN NOT NULL DEFAULT false;

ALTER TABLE recording_results
    -- 후처리 검증 직후 결과 파일의 해시와 수정 시각. 해시가 없는 결과(이전 버전이 만든 것)는 올리지 않는다
    ADD COLUMN sha256           VARCHAR(64),
    ADD COLUMN file_modified_at TIMESTAMPTZ,
    ADD COLUMN object_key       VARCHAR(255),
    ADD COLUMN object_etag      VARCHAR(64),
    ADD COLUMN local_cleaned_at TIMESTAMPTZ,
    ADD CONSTRAINT uk_recording_results_object UNIQUE (object_key),
    ADD CONSTRAINT ck_recording_results_hash CHECK (
        (sha256 IS NULL AND file_modified_at IS NULL)
        OR (sha256 ~ '^[0-9a-f]{64}$' AND file_modified_at IS NOT NULL AND relative_path IS NOT NULL)),
    ADD CONSTRAINT ck_recording_results_object CHECK (
        (object_key IS NULL AND object_etag IS NULL AND local_cleaned_at IS NULL)
        OR (object_key ~ '^recordings/[0-9a-f]{32}/[0-9a-f-]{36}\.mp4$' AND object_etag IS NOT NULL
            AND sha256 IS NOT NULL));

-- 공개했고 로컬 정리가 남은 결과
CREATE INDEX ix_recording_results_uncleaned ON recording_results (recording_id)
    WHERE object_key IS NOT NULL AND local_cleaned_at IS NULL;
