-- streaming 송출 세션 스키마(ST-W07). 근거: source-plan 3장, ST-D011(상태·전이), ST-D012(유효 세션 방송당 하나), ST-D014(자격증명 해시만 저장).
-- 버전 번호는 날짜형(V<yyyymmdd>_<순번>)으로 모듈 사이 충돌을 피한다.
-- broadcast_id·publisher_id는 다른 모듈 데이터의 논리 참조라 FK를 두지 않는다(module.md 5장).
-- 자격증명 원문 열은 없다. credential_hash는 원문의 SHA-256 소문자 hex 64자다. 만료 판정(now >= credential_expires_at)은 애플리케이션이 한다(ST-D013).

CREATE TABLE stream_sessions (
    id                    UUID         PRIMARY KEY,
    broadcast_id          BIGINT       NOT NULL,
    publisher_id          BIGINT       NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    connection_id         VARCHAR(150),
    credential_hash       VARCHAR(64)  NOT NULL,
    credential_expires_at TIMESTAMPTZ  NOT NULL,
    started_at            TIMESTAMPTZ,
    ended_at              TIMESTAMPTZ,
    version               BIGINT       NOT NULL,
    created_at            TIMESTAMPTZ  NOT NULL,
    updated_at            TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_stream_sessions_credential_hash UNIQUE (credential_hash),
    CONSTRAINT ck_stream_sessions_credential_hash CHECK (credential_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_stream_sessions_status CHECK (
        status IN ('PREPARING', 'CONNECTING', 'ACTIVE', 'STOPPING', 'CLOSED', 'FAILED')),
    -- 상태별 불변식(ST-D011). 연결 식별자는 Publish 인증 통과(CONNECTING) 뒤, 시작 시각은 실제 송출(ACTIVE) 뒤에 생긴다.
    -- 끝난 상태는 진입 경로가 여럿이다: PREPARING에서 온 CLOSED·FAILED는 연결 식별자·시작 시각이 없고, FAILED는 실제 송출 전에만 생긴다.
    CONSTRAINT ck_stream_sessions_status_columns CHECK (
        (status = 'PREPARING'
            AND connection_id IS NULL AND started_at IS NULL AND ended_at IS NULL)
        OR (status = 'CONNECTING'
            AND connection_id IS NOT NULL AND started_at IS NULL AND ended_at IS NULL)
        OR (status IN ('ACTIVE', 'STOPPING')
            AND connection_id IS NOT NULL AND started_at IS NOT NULL AND ended_at IS NULL)
        OR (status = 'CLOSED'
            AND ended_at IS NOT NULL AND (started_at IS NULL OR connection_id IS NOT NULL))
        OR (status = 'FAILED'
            AND ended_at IS NOT NULL AND started_at IS NULL)),
    CONSTRAINT ck_stream_sessions_time_order CHECK (
        started_at IS NULL OR ended_at IS NULL OR started_at <= ended_at)
);

-- 방송당 유효 세션(끝나지 않은 상태)은 하나다(ST-D012). 대체는 같은 트랜잭션에서 기존 세션 UPDATE 뒤 새 세션 INSERT 순서여야 한다
CREATE UNIQUE INDEX ux_stream_sessions_valid_broadcast ON stream_sessions (broadcast_id)
    WHERE status IN ('PREPARING', 'CONNECTING', 'ACTIVE', 'STOPPING');
