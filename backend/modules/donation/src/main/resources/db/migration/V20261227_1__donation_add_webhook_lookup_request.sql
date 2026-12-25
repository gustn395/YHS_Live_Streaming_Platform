-- Webhook 조회 예약(DN-W08, DN-BE-07). 근거: DN-D055, DN-D057. 정기 조회의 next_lookup_at·lookup_count와 따로 둔다.

ALTER TABLE donation_orders
    -- 처리하지 않은 예약의 첫 수신 시각이자 재시도 기한의 기준. NULL이면 예약이 없다
    ADD COLUMN webhook_first_received_at TIMESTAMPTZ,
    -- 다음 예약 조회를 시작할 수 있는 시각. 최소 간격을 지키도록 예약이 끝나도 남긴다
    ADD COLUMN webhook_lookup_allowed_at TIMESTAMPTZ,
    -- 수신할 때마다 1씩 는다. 조회하는 동안 온 알림을 구분한다. 시각은 같은 마이크로초의 수신을 구분하지 못한다
    ADD COLUMN webhook_receipt_no        BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_donation_orders_webhook_request CHECK (webhook_receipt_no >= 0
        AND (webhook_first_received_at IS NULL OR webhook_lookup_allowed_at IS NOT NULL));

-- 처리하지 않은 예약만 담는 부분 인덱스
CREATE INDEX ix_donation_orders_webhook_lookup_allowed_at ON donation_orders (webhook_lookup_allowed_at)
    WHERE webhook_first_received_at IS NOT NULL;
