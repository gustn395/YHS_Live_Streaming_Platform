-- Outbox 전달(DN-W06, DN-BE-05). 근거: DN-D044~DN-D046.
-- 이미 있는 행은 모두 PENDING이고 failure_reason·sent_at이 비어 있어 아래 제약을 만족한다.

ALTER TABLE donation_outbox
    -- 기한 초과·소비자 영구 거부·취소 감지(DN-D046 (3)). FAILED에만 있고 FAILED면 반드시 있다
    ADD CONSTRAINT ck_donation_outbox_failure_reason CHECK (
        (status = 'FAILED') = (failure_reason IS NOT NULL)
        AND (failure_reason IS NULL OR failure_reason IN ('EXPIRED', 'REJECTED', 'CANCELED'))),
    ADD CONSTRAINT ck_donation_outbox_sent_at CHECK ((status = 'SENT') = (sent_at IS NOT NULL));

-- 전달 대기 행만 담는 부분 인덱스. 앞은 전달 대상, 뒤는 기한이 지난 행을 찾는다
CREATE INDEX ix_donation_outbox_pending_next_attempt_at ON donation_outbox (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX ix_donation_outbox_pending_created_at ON donation_outbox (created_at) WHERE status = 'PENDING';
