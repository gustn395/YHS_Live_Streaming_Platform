package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.donation.app.DonationCursor;
import com.yhs.livestreaming.donation.app.DonationSummary;
import com.yhs.livestreaming.donation.app.PublicDonation;
import com.yhs.livestreaming.donation.app.PublicDonationRepository;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** DN-T022·T023(DN-W07): 공개 조건, 복합 커서 순서와 페이지 경계, 합계를 실제 PostgreSQL에서 본다(DN-D048~DN-D050). */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({PublicDonationRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class PublicDonationRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long BROADCAST = 7;
    private static final Instant TIME = Instant.parse("2026-12-25T08:00:00.123456Z");

    @Autowired
    private PublicDonationRepository donations;

    @Autowired
    private JdbcTemplate jdbc;

    private long donate(long broadcastId, long amount, String message, Instant completedAt) {
        long orderPk = jdbc.queryForObject("""
                INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, recipient_id, amount,
                    message, status, expires_at, created_at, updated_at)
                VALUES (gen_random_uuid(), gen_random_uuid(), ?, 42, 9, ?, ?, 'COMPLETED', now(), now(), now())
                RETURNING id
                """, Long.class, broadcastId, amount, message);
        return jdbc.queryForObject("""
                INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, message, completed_at)
                VALUES (?, ?, 42, 9, ?, ?, ?) RETURNING id
                """, Long.class, orderPk, broadcastId, amount, message, completedAt.atOffset(ZoneOffset.UTC));
    }

    private long donateAt(Instant completedAt) {
        return donate(BROADCAST, 5_000, null, completedAt);
    }

    private void updateOrderOf(long donationId, String assignment) {
        jdbc.update("UPDATE donation_orders SET " + assignment
                + " WHERE id = (SELECT order_id FROM donations WHERE id = ?)", donationId);
    }

    private static List<Long> ids(List<PublicDonation> page) {
        return page.stream().map(PublicDonation::donationId).toList();
    }

    private static DonationCursor after(PublicDonation donation) {
        return new DonationCursor(donation.completedAt(), donation.donationId());
    }

    /** 끝까지 한 건씩 넘긴 ID. 모든 후원이 한 번씩 페이지 경계가 된다. */
    private List<Long> walkOneByOne() {
        List<Long> seen = new ArrayList<>();
        DonationCursor cursor = null;
        while (seen.size() < 50) {
            List<PublicDonation> page = donations.findPage(BROADCAST, cursor, 1);
            if (page.isEmpty()) {
                return seen;
            }
            seen.add(page.get(0).donationId());
            cursor = after(page.get(0));
        }
        throw new AssertionError("끝나지 않는다: " + seen);
    }

    @Test
    void readsTheStoredValuesOfThisBroadcastOnly() {
        long withMessage = donate(BROADCAST, 1_000, "<b>응원</b>", TIME);
        long withoutMessage = donate(BROADCAST, 1_000_000, null, TIME.minusSeconds(1));
        donate(8, 5_000, "다른 방송", TIME);

        assertThat(donations.findPage(BROADCAST, null, 10)).containsExactly(
                new PublicDonation(withMessage, 42, 1_000, "<b>응원</b>", TIME),
                new PublicDonation(withoutMessage, 42, 1_000_000, null, TIME.minusSeconds(1)));
        assertThat(donations.summarize(BROADCAST)).isEqualTo(new DonationSummary(1_001_000, 2));
    }

    @Test
    void ordersByTimeThenIdAndStopsAtTheLimit() {
        long oldest = donateAt(TIME.minusSeconds(1));
        long newest = donateAt(TIME.plusSeconds(1));
        long sameTimeFirst = donateAt(TIME);
        long sameTimeSecond = donateAt(TIME);

        assertThat(ids(donations.findPage(BROADCAST, null, 10)))
                .containsExactly(newest, sameTimeSecond, sameTimeFirst, oldest);
        assertThat(ids(donations.findPage(BROADCAST, null, 3))).containsExactly(newest, sameTimeSecond, sameTimeFirst);
    }

    @Test
    void walksDonationsConfirmedAtTheSameMicrosecondWithoutGapsOrRepeats() {
        long first = donateAt(TIME);
        long second = donateAt(TIME);
        long third = donateAt(TIME);

        assertThat(walkOneByOne()).containsExactly(third, second, first);
    }

    @Test
    void walksDonationsApartByOneMicrosecondWithinAMillisecond() {
        long middle = donateAt(TIME);
        long latest = donateAt(TIME.plusNanos(1_000));
        long earliest = donateAt(TIME.minusNanos(1_000));

        assertThat(walkOneByOne()).containsExactly(latest, middle, earliest);
    }

    @Test
    void changesBetweenPagesNeverRepeatADonation() {
        long third = donateAt(TIME.minusSeconds(3));
        long second = donateAt(TIME.minusSeconds(2));
        long first = donateAt(TIME.minusSeconds(1));
        DonationCursor cursor = after(donations.findPage(BROADCAST, null, 1).get(0));

        donateAt(TIME); // 첫 페이지 뒤에 들어온 후원
        updateOrderOf(first, "status = 'REFUNDED'"); // 커서가 가리키던 후원
        updateOrderOf(second, "partial_canceled_at = now()"); // 아직 보지 않은 후원

        assertThat(ids(donations.findPage(BROADCAST, cursor, 10))).containsExactly(third);
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, names = "COMPLETED", mode = EnumSource.Mode.EXCLUDE)
    void onlyCompletedOrdersArePublic(DonationOrderStatus status) {
        long shown = donateAt(TIME);
        long hidden = donateAt(TIME);
        updateOrderOf(hidden, "status = '" + status + "'");

        assertThat(ids(donations.findPage(BROADCAST, null, 10))).containsExactly(shown);
        assertThat(donations.summarize(BROADCAST)).isEqualTo(new DonationSummary(5_000, 1));
    }

    @Test
    void aPartiallyCanceledDonationIsHiddenEntirely() {
        long shown = donateAt(TIME);
        long hidden = donateAt(TIME);
        updateOrderOf(hidden, "partial_canceled_at = now()");

        assertThat(ids(donations.findPage(BROADCAST, null, 10))).containsExactly(shown);
        assertThat(donations.summarize(BROADCAST)).isEqualTo(new DonationSummary(5_000, 1));
    }

    @Test
    void aBroadcastWithoutDonationsSumsToZero() {
        assertThat(donations.findPage(BROADCAST, null, 10)).isEmpty();
        assertThat(donations.summarize(BROADCAST)).isEqualTo(new DonationSummary(0, 0));
    }

    /** 공개·비공개를 섞은 데이터에서 목록 전체와 합계가 같고 {@code int}를 넘는다. */
    @Test
    void theSummaryMatchesTheWholeListBeyondTheIntRange() {
        jdbc.update("""
                INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, recipient_id, amount,
                    status, partial_canceled_at, expires_at, created_at, updated_at)
                SELECT gen_random_uuid(), gen_random_uuid(), 7, 42, 9, 1000000,
                    CASE WHEN n % 5 = 0 THEN 'REFUNDED' ELSE 'COMPLETED' END,
                    CASE WHEN n % 5 = 1 THEN now() END, now(), now(), now()
                FROM generate_series(1, 5000) n
                """);
        jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, completed_at) "
                + "SELECT id, broadcast_id, donor_id, recipient_id, amount, now() FROM donation_orders");

        List<PublicDonation> all = donations.findPage(BROADCAST, null, 5_000);
        DonationSummary summary = donations.summarize(BROADCAST);

        assertThat(summary).isEqualTo(new DonationSummary(3_000_000_000L, 3_000));
        assertThat(all).hasSize(3_000);
        assertThat(all.stream().mapToLong(PublicDonation::amount).sum()).isEqualTo(summary.totalAmount());
    }

    /** 형식 검사를 통과하는 커서 시각의 양 끝을 PostgreSQL도 받는다(DN-D049 (4)). */
    @Test
    void acceptsTheEarliestAndLatestCursorTimes() {
        long donation = donateAt(TIME);
        Instant latest = Instant.ofEpochSecond(Long.MAX_VALUE / 1_000_000, Long.MAX_VALUE % 1_000_000 * 1_000);

        assertThat(ids(donations.findPage(BROADCAST, new DonationCursor(latest, Long.MAX_VALUE), 10)))
                .containsExactly(donation);
        assertThat(donations.findPage(BROADCAST, new DonationCursor(Instant.EPOCH, 1), 10)).isEmpty();
    }

    /**
     * 방송별 조회 인덱스를 채택한 이유가 유지되는지 본다(DN-D050 (5), 수치는 docs/donation/regression-log.md). 깊은 페이지도 다른 방송이나 앞
     * 페이지의 후원을 읽지 않는다. 플래너 설정과 실행 계획의 모양은 고정하지 않고 PostgreSQL이 이 트랜잭션에 대해 센 행 수만 본다.
     */
    @Test
    void aDeepPageReadsOnlyItsOwnRows() {
        jdbc.update("""
                INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, recipient_id, amount,
                    status, expires_at, created_at, updated_at)
                SELECT gen_random_uuid(), gen_random_uuid(), 1 + n % 40, 42, 9, 5000, 'COMPLETED', now(),
                    '2026-12-01T00:00:00Z'::timestamptz + n * interval '1 second', now()
                FROM generate_series(0, 39999) n
                """);
        jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, completed_at) "
                + "SELECT id, broadcast_id, donor_id, recipient_id, amount, created_at FROM donation_orders");
        jdbc.execute("ANALYZE donations");
        jdbc.execute("ANALYZE donation_orders");
        PublicDonation deep = donations.findPage(BROADCAST, null, 900).get(899);
        long before = donationRowsRead();

        List<PublicDonation> page = donations.findPage(BROADCAST, after(deep), 21);

        assertThat(page).hasSize(21);
        assertThat(donationRowsRead() - before).isLessThanOrEqualTo(100); // 이 방송의 남은 후원
    }

    private long donationRowsRead() {
        return jdbc.queryForObject("SELECT seq_tup_read + idx_tup_fetch FROM pg_stat_xact_user_tables "
                + "WHERE relname = 'donations'", Long.class);
    }
}
