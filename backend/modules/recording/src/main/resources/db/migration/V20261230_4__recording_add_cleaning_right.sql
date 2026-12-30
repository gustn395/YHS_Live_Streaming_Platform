-- 공개한 결과의 로컬 파일을 지울 권한(RC-D068). 공개를 보류로 바꾸는 것과 순서를 정한다.
-- 비울 수 있는 열이라 이전 버전의 Backend가 그대로 쓴다. 이전 버전은 권한을 적지 않고 정리를 끝내므로, 끝난 시각과 묶는 제약은 두지 않는다.

ALTER TABLE recording_results
    -- 권한을 얻은 시각. 그 뒤에 보류돼도 정리를 이어서 끝낸다
    ADD COLUMN local_cleaning_started_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_recording_results_cleaning CHECK (local_cleaning_started_at IS NULL OR object_key IS NOT NULL);
