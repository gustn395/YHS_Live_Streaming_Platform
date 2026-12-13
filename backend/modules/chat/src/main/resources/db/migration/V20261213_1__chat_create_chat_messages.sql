-- chat 메시지 스키마(CH-W02, CH-BE-01). 근거: source-plan 3장, CH-D006~CH-D010.
-- 버전 번호는 날짜형(V<yyyymmdd>_<순번>)으로 모듈 사이 충돌을 피한다.
-- broadcast_id·sender_id는 다른 모듈 데이터의 논리 참조라 FK를 두지 않는다(module.md 5장).
-- 닉네임은 저장하지 않는다(CH-D009). 후원 전용 컬럼과 TEXT 외 유형은 그 기능의 Issue가 Flyway로 추가한다(CH-D010).
-- 본문 입력 규칙(제어 문자·surrogate·앞뒤 공백·코드 포인트 300)의 원본은 Domain(MessageContent)이다(CH-D006). 여기서는 빈 값만 막는다.

CREATE TABLE chat_messages (
    -- 같은 방송 안에서 ID 순서 = 커밋 순서를 저장소가 방송별 잠금으로 보장한다(CH-D008). 발급 순서를 흐트러뜨리지 않도록
    -- ID 직접 삽입을 막고(GENERATED ALWAYS) 시퀀스 캐시는 1로 둔다.
    id                BIGINT GENERATED ALWAYS AS IDENTITY (CACHE 1) PRIMARY KEY,
    broadcast_id      BIGINT       NOT NULL,
    sender_id         BIGINT       NOT NULL,
    client_message_id UUID         NOT NULL,
    message_type      VARCHAR(20)  NOT NULL,
    content           VARCHAR(300) NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    deleted_at        TIMESTAMPTZ,
    -- 멱등 키(CH-D007). 행이 만료 삭제되면 키도 함께 사라진다
    CONSTRAINT uk_chat_messages_sender_client_message UNIQUE (sender_id, client_message_id),
    CONSTRAINT ck_chat_messages_message_type CHECK (message_type IN ('TEXT')),
    CONSTRAINT ck_chat_messages_content_not_empty CHECK (char_length(content) >= 1)
);

-- 방송별 기록 조회·커서(messageId 기준, CH-D008)
CREATE INDEX ix_chat_messages_broadcast_id_id ON chat_messages (broadcast_id, id);

-- 보관기간 만료 삭제(원문 C-11, CH-BE-10)
CREATE INDEX ix_chat_messages_created_at ON chat_messages (created_at);
