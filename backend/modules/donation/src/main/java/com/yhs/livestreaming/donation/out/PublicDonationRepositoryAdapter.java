package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationCursor;
import com.yhs.livestreaming.donation.app.DonationSummary;
import com.yhs.livestreaming.donation.app.PublicDonation;
import com.yhs.livestreaming.donation.app.PublicDonationRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * {@link PublicDonationRepository}의 PostgreSQL 구현. donation 소유 테이블만 읽는다. 상태와 부분 취소 감지 시각이 주문에만 있어 주문과
 * 조인한다.
 */
@Repository
public class PublicDonationRepositoryAdapter implements PublicDonationRepository {

    /** 한 방송의 공개 후원(DN-D050 (1)). 목록과 합계가 이 조건 하나를 함께 쓴다. */
    private static final String PUBLIC_DONATIONS = """
            FROM donations d JOIN donation_orders o ON o.id = d.order_id
            WHERE d.broadcast_id = ? AND o.status = 'COMPLETED' AND o.partial_canceled_at IS NULL
            """;
    private static final String SELECT_ITEMS =
            "SELECT d.id, d.donor_id, d.amount, d.message, d.completed_at " + PUBLIC_DONATIONS;
    private static final String AFTER_CURSOR = "AND (d.completed_at, d.id) < (?, ?) ";
    private static final String NEWEST_FIRST = "ORDER BY d.completed_at DESC, d.id DESC LIMIT ?";
    private static final String FIRST_PAGE = SELECT_ITEMS + NEWEST_FIRST;
    private static final String NEXT_PAGE = SELECT_ITEMS + AFTER_CURSOR + NEWEST_FIRST;
    private static final String SUMMARY =
            "SELECT COALESCE(SUM(d.amount), 0) AS total_amount, COUNT(*) AS donation_count " + PUBLIC_DONATIONS;

    private static final RowMapper<PublicDonation> ITEM = (row, number) -> new PublicDonation(row.getLong("id"),
            row.getLong("donor_id"), row.getLong("amount"), row.getString("message"),
            row.getObject("completed_at", OffsetDateTime.class).toInstant());

    private final JdbcTemplate jdbc;

    PublicDonationRepositoryAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<PublicDonation> findPage(long broadcastId, DonationCursor after, int limit) {
        if (after == null) {
            return jdbc.query(FIRST_PAGE, ITEM, broadcastId, limit);
        }
        return jdbc.query(NEXT_PAGE, ITEM, broadcastId, after.completedAt().atOffset(ZoneOffset.UTC),
                after.donationId(), limit);
    }

    /** PostgreSQL은 BIGINT 합계를 NUMERIC으로 준다. {@code long}을 넘으면 잘라 내지 않고 예외가 난다. */
    @Override
    public DonationSummary summarize(long broadcastId) {
        return jdbc.queryForObject(SUMMARY, (row, number) -> new DonationSummary(
                row.getBigDecimal("total_amount").longValueExact(), row.getLong("donation_count")), broadcastId);
    }
}
