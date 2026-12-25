-- 방송별 공개 후원 목록(DN-W07, DN-BE-06). 근거: DN-D048·DN-D050 (5).
-- 목록 쿼리의 방송 조건·정렬·커서 비교와 열 순서가 같다. 공개 여부는 주문에만 있어 부분 인덱스로 만들지 않는다.
-- 채택 근거 수치의 원본은 docs/donation/regression-log.md다(회귀 검증: PublicDonationRepositoryAdapterTest).
CREATE INDEX ix_donations_broadcast_id_completed_at_id ON donations (broadcast_id, completed_at DESC, id DESC);
