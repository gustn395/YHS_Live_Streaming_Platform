-- 후원 메시지(CH-W13, CH-BE-12). 근거: CH-D071. donation_id는 다른 모듈 데이터의 논리 참조라 FK를 두지 않는다.
-- 금액은 표시용 사본이고 거래의 원본은 donation이다.

ALTER TABLE chat_messages
    ADD COLUMN donation_id     BIGINT,
    ADD COLUMN donation_amount BIGINT,
    ALTER COLUMN client_message_id DROP NOT NULL,
    ALTER COLUMN content DROP NOT NULL,
    DROP CONSTRAINT ck_chat_messages_message_type,
    -- 후원 하나는 메시지 한 건이다(CH-D074)
    ADD CONSTRAINT uk_chat_messages_donation_id UNIQUE (donation_id),
    ADD CONSTRAINT ck_chat_messages_message_type CHECK (message_type IN ('TEXT', 'DONATION')),
    -- CHECK는 결과가 NULL이면 통과하므로 필수 값에 IS NOT NULL을 직접 적는다. 빈 본문은 기존 ck_chat_messages_content_not_empty가 막는다
    ADD CONSTRAINT ck_chat_messages_text_values CHECK (
        message_type <> 'TEXT' OR (
            client_message_id IS NOT NULL AND content IS NOT NULL
            AND donation_id IS NULL AND donation_amount IS NULL)),
    ADD CONSTRAINT ck_chat_messages_donation_values CHECK (
        message_type <> 'DONATION' OR (
            client_message_id IS NULL
            AND donation_id IS NOT NULL AND donation_id > 0
            AND donation_amount IS NOT NULL AND donation_amount > 0));
