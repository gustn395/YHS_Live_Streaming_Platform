-- 다시보기 삭제와 물리 정리(RC-D069~RC-D076). 이전 버전의 Backend로 되돌려도 지운 녹화가 다시 공개되지 않게 한다
-- (docs/recording/PROGRESS.md 3.10).

ALTER TABLE recordings
    -- 소유자가 지웠거나 방송의 삭제를 확인한 시각. 되돌리지 않는다
    ADD COLUMN deleted_at          TIMESTAMPTZ,
    -- 물리 정리에 이어서 실패한 횟수와 다시 할 시각(RC-D072). 로컬 파일과 객체가 서로를 기다리게 하지 않도록 따로 둔다
    ADD COLUMN local_purge_failure_count  INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN local_purge_next_at        TIMESTAMPTZ,
    ADD COLUMN object_purge_failure_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN object_purge_next_at       TIMESTAMPTZ,
    -- 로컬 파일을 모두 지운 시각. Storage가 없거나 장애여도 남는다. 늦은 파일이 나타나면 비운다
    ADD COLUMN local_purged_at     TIMESTAMPTZ,
    -- 객체까지 없는 것을 확인하고 하위 자료를 지운 시각(RC-D073)
    ADD COLUMN purged_at           TIMESTAMPTZ,
    -- 지운 녹화를 처리하거나 공개하는 상태로 바꾸지 못하게 한다. 삭제를 모르는 이전 버전에서도 지켜진다
    ADD CONSTRAINT ck_recordings_deleted CHECK (
        deleted_at IS NULL OR status NOT IN ('PROCESSING', 'PROCESSED', 'PUBLISHED')),
    ADD CONSTRAINT ck_recordings_purge CHECK (
        local_purge_failure_count >= 0 AND object_purge_failure_count >= 0
        AND (purged_at IS NULL OR local_purged_at IS NOT NULL)),
    -- 지워서 내린 녹화에는 보류 이유가 없다
    DROP CONSTRAINT ck_recordings_hold_reason,
    ADD CONSTRAINT ck_recordings_hold_reason CHECK (
        (status = 'WITHHELD' AND hold_reason IS NOT NULL
            AND hold_reason IN ('LOST', 'UNDETERMINED', 'UNSUPPORTED_TRACKS', 'BOUNDARY_UNKNOWN'))
        OR (status = 'WITHHELD' AND hold_reason IS NULL AND deleted_at IS NOT NULL)
        OR (status <> 'WITHHELD' AND hold_reason IS NULL));

CREATE INDEX ix_recordings_deleted_unpurged ON recordings (id) WHERE deleted_at IS NOT NULL AND purged_at IS NULL;
CREATE INDEX ix_recordings_ended_unpurged ON recordings (broadcast_ended_at) WHERE purged_at IS NULL;
CREATE INDEX ix_recording_objects_recording ON recording_objects (recording_id);
