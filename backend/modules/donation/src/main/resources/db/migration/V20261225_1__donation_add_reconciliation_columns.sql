-- 결제 대사(DN-W05, DN-BE-04). 근거: DN-D031~DN-D035.

ALTER TABLE donation_orders
    -- 최초로 UNKNOWN이 된 시각. 재조회로 바꾸지 않는다(DN-D033 (2))
    ADD COLUMN unknown_since         TIMESTAMPTZ,
    -- 다음 결제 조회 시각. UNKNOWN과 자동 조회 기간의 COMPLETED에만 있다(DN-D033 (1), DN-D034 (4))
    ADD COLUMN next_lookup_at        TIMESTAMPTZ,
    -- 지금 상태가 된 뒤의 조회 횟수
    ADD COLUMN lookup_count          INTEGER NOT NULL DEFAULT 0,
    -- 장기 미해결 ERROR 로그를 남긴 시각(DN-D033 (3))
    ADD COLUMN unresolved_logged_at  TIMESTAMPTZ,
    -- 외부 부분 취소를 처음 감지한 시각(DN-D035 (2))
    ADD COLUMN partial_canceled_at   TIMESTAMPTZ,
    -- 대사가 실패로 끝낸 근거가 된 결제 상태. API 응답에는 내보내지 않는다(DN-D032 (5))
    ADD COLUMN lookup_failure_status VARCHAR(20),
    ADD CONSTRAINT ck_donation_orders_lookup_count CHECK (lookup_count >= 0),
    -- 승인 거절 코드(failure_code)와 함께 저장될 수 없다
    ADD CONSTRAINT ck_donation_orders_lookup_failure_status CHECK (lookup_failure_status IS NULL
        OR (status = 'FAILED' AND failure_code IS NULL AND lookup_failure_status IN ('ABORTED', 'EXPIRED')));

-- 이미 있는 주문도 대사 대상에 넣는다. updated_at은 앱이 UNKNOWN으로 바꾼 시각이다. DB를 직접 고친 행에서는 근사값이다(DN-D033 (5))
UPDATE donation_orders SET unknown_since = updated_at, next_lookup_at = now() WHERE status = 'UNKNOWN';
UPDATE donation_orders o SET next_lookup_at = d.completed_at + interval '1 day'
FROM donations d WHERE d.order_id = o.id AND o.status = 'COMPLETED';

-- 대사 대상만 담는 부분 인덱스
CREATE INDEX ix_donation_orders_pending_expires_at ON donation_orders (expires_at) WHERE status = 'PENDING';
CREATE INDEX ix_donation_orders_approving_updated_at ON donation_orders (updated_at) WHERE status = 'APPROVING';
CREATE INDEX ix_donation_orders_unknown_next_lookup_at ON donation_orders (next_lookup_at) WHERE status = 'UNKNOWN';
CREATE INDEX ix_donation_orders_completed_next_lookup_at ON donation_orders (next_lookup_at)
    WHERE status = 'COMPLETED' AND next_lookup_at IS NOT NULL;
