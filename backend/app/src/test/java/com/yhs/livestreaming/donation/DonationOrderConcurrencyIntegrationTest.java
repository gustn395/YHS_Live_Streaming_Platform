package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.yhs.livestreaming.donation.app.DonationErrorCode;
import com.yhs.livestreaming.donation.app.DonationOrderCommand;
import com.yhs.livestreaming.donation.app.DonationOrderCreateService;
import com.yhs.livestreaming.donation.app.DonationOrderPlacement;
import com.yhs.livestreaming.donation.app.DonationOrderService;
import com.yhs.livestreaming.global.error.BusinessException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;

/**
 * DN-T040과 DN-T007의 경합: 실제 PostgreSQL의 UNIQUE·행 잠금으로 겹친 요청을 본다. 순서를 정해야 하는 경우는 상대 트랜잭션을 커밋하지 않은 채
 * 두고, 서비스가 DB 잠금에서 기다리는 것을 확인한 뒤 끝낸다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
class DonationOrderConcurrencyIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(10);

    @Autowired
    private DonationOrderCreateService creation;

    @Autowired
    private DonationOrderService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final ExecutorService pool = Executors.newFixedThreadPool(8);
    private final UUID requestId = UUID.randomUUID();
    private DonationFixtures fixtures;
    private long donor;
    private long owner;
    private long broadcast;

    @BeforeEach
    void setUp() {
        fixtures = new DonationFixtures(jdbc);
        donor = fixtures.member("ACTIVE");
        owner = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(owner, "LIVE");
    }

    @AfterEach
    void cleanUp() throws Exception {
        pool.shutdownNow();
        assertThat(pool.awaitTermination(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        fixtures.cleanUp();
    }

    private DonationOrderPlacement create(long amount) {
        return creation.create(new DonationOrderCommand(donor, donor, broadcast, amount, null, requestId));
    }

    /** 이 DB에서 다른 트랜잭션의 잠금을 기다리는 세션이 생길 때까지 기다린다. */
    private void awaitLockWait() {
        Instant deadline = Instant.now().plus(WAIT);
        while (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                + "AND wait_event_type = 'Lock' AND query ILIKE '%donation_orders%'", Integer.class) == 0) {
            assertThat(Instant.now()).as("서비스가 잠금에서 기다려야 한다").isBefore(deadline);
            Thread.onSpinWait();
        }
    }

    /** {@code first}를 커밋하지 않은 채 {@code second}를 시작하고, second가 잠금에서 기다리면 first를 끝낸다. */
    private <T> Future<T> overlap(Runnable first, Callable<T> second, boolean commitFirst) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            first.run();
            Future<T> running = pool.submit(second);
            awaitLockWaitOutsideThisTransaction();
            if (!commitFirst) {
                status.setRollbackOnly();
            }
            return running;
        });
    }

    /** pg_stat_activity는 트랜잭션 안에서 스냅샷이 고정되므로 다른 연결에서 본다. */
    private void awaitLockWaitOutsideThisTransaction() {
        try {
            pool.submit(this::awaitLockWait).get(WAIT.toSeconds() + 5, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    @Test
    void parallelRequestsWithTheSameIdCreateOneOrder() throws Exception { // DN-T040
        CountDownLatch start = new CountDownLatch(1);
        List<Future<DonationOrderPlacement>> results = IntStream.range(0, 8).mapToObj(i -> pool.submit(() -> {
            start.await();
            return create(5_000);
        })).toList();
        start.countDown();

        Set<UUID> orderIds = new HashSet<>();
        int created = 0;
        for (Future<DonationOrderPlacement> result : results) {
            DonationOrderPlacement placement = result.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            orderIds.add(placement.order().orderId());
            created += placement.created() ? 1 : 0;
        }
        assertThat(orderIds).hasSize(1);
        assertThat(created).isOne();
        assertThat(fixtures.orderCount()).isOne();
    }

    @Test
    void losingTheUniqueRaceReturnsTheCommittedOrder() throws Exception { // DN-T040
        UUID[] winner = new UUID[1];
        Future<DonationOrderPlacement> loser = overlap(
                () -> winner[0] = fixtures.order(donor, owner, broadcast, requestId, "PENDING"), () -> create(5_000), true);

        DonationOrderPlacement placement = loser.get(WAIT.toSeconds(), TimeUnit.SECONDS);

        assertThat(placement.created()).isFalse();
        assertThat(placement.order().orderId()).isEqualTo(winner[0]);
        assertThat(fixtures.orderCount()).isOne();
    }

    @Test
    void losingTheUniqueRaceToDifferentContentIsAConflict() throws Exception { // DN-T040
        Future<Throwable> loser = overlap(() -> fixtures.order(donor, owner, broadcast, requestId, "PENDING"),
                () -> catchThrowable(() -> create(9_000)), true);

        assertThat(loser.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(DonationErrorCode.REQUEST_ID_CONFLICT));
        assertThat(fixtures.orderCount()).isOne();
    }

    @Test
    void createsTheOrderWhenTheOverlappingTransactionRollsBack() throws Exception { // DN-T040
        Future<DonationOrderPlacement> survivor = overlap(
                () -> fixtures.order(donor, owner, broadcast, requestId, "PENDING"), () -> create(5_000), false);

        assertThat(survivor.get(WAIT.toSeconds(), TimeUnit.SECONDS).created()).isTrue();
        assertThat(fixtures.orderCount()).isOne();
    }

    @Test
    void anotherUniqueViolationIsNotRecovered() { // DN-T040, DN-D023 (4)
        fixtures.order(donor, owner, broadcast, UUID.randomUUID(), "PENDING");
        jdbc.execute("CREATE UNIQUE INDEX test_one_order_per_donor ON donation_orders (donor_id)");
        try {
            assertThat(catchThrowable(() -> create(5_000))).isInstanceOf(DataAccessException.class);
            assertThat(fixtures.orderCount()).isOne();
        } finally {
            jdbc.execute("DROP INDEX test_one_order_per_donor");
        }
    }

    /** 승인 선점(DN-BE-03)과 같은 조건부 전이가 먼저 커밋되면 결제 포기는 주문을 바꾸지 않는다. */
    @Test
    void cancelLosesToAnApprovalThatCommitsFirst() throws Exception { // DN-T007
        UUID orderId = fixtures.order(donor, owner, broadcast, requestId, "PENDING");
        Future<Throwable> cancel = overlap(
                () -> jdbc.update("UPDATE donation_orders SET status = 'APPROVING' WHERE order_id = ?", orderId),
                () -> catchThrowable(() -> service.cancel(orderId, donor)), true);

        assertThat(cancel.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(DonationErrorCode.ORDER_NOT_CANCELABLE));
        assertThat(fixtures.row(orderId)).containsEntry("status", "APPROVING");
    }
}
