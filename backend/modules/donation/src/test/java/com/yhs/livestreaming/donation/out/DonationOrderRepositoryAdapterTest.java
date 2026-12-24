package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DuplicateDonationRequestException;
import com.yhs.livestreaming.donation.domain.DonationAmount;
import com.yhs.livestreaming.donation.domain.DonationMessage;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * DN-T001·T006·T007·T040·T042: 주문 저장소 Adapter를 실제 PostgreSQL에서 본다. 각 트랜잭션이 커밋되도록 테스트 트랜잭션을 끈다. 동시 요청의 경합은
 * app {@code DonationOrderConcurrencyIntegrationTest}가 본다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({DonationOrderRepositoryAdapter.class, GlobalJpaConfig.class})
@Testcontainers
class DonationOrderRepositoryAdapterTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long DONOR = 42;
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.123456Z");
    private static final Instant EXPIRES = NOW.plus(Duration.ofMinutes(30));

    @Autowired
    private DonationOrderRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM donation_orders");
    }

    private static DonationOrder order(UUID orderId, UUID requestId, long donorId) {
        return DonationOrder.place(orderId, requestId, 7, donorId, 9, new DonationAmount(5_000), DonationMessage.of("응원"),
                NOW, Duration.ofMinutes(30));
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    private UUID append() {
        UUID orderId = UUID.randomUUID();
        inTransaction(() -> repository.append(order(orderId, UUID.randomUUID(), DONOR)));
        return orderId;
    }

    private String storedStatus(UUID orderId) {
        return jdbc.queryForObject("SELECT status FROM donation_orders WHERE order_id = ?", String.class, orderId);
    }

    private Instant stored(String column, UUID orderId) {
        return jdbc.queryForObject("SELECT " + column + " FROM donation_orders WHERE order_id = ?", OffsetDateTime.class,
                orderId).toInstant();
    }

    @Test
    void appendReturnsTheStoredValues() {
        UUID orderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();

        DonationOrder saved = inTransaction(() -> repository.append(order(orderId, requestId, DONOR)));

        assertThat(saved.getCreatedAt()).isEqualTo(stored("created_at", orderId));
        assertThat(saved.getExpiresAt()).isEqualTo(stored("expires_at", orderId)).isEqualTo(EXPIRES);
        DonationOrder found = repository.findByOrderIdAndDonor(orderId, DONOR).orElseThrow();
        assertThat(found.getClientRequestId()).isEqualTo(requestId);
        assertThat(found.getBroadcastId()).isEqualTo(7);
        assertThat(found.getDonorId()).isEqualTo(DONOR);
        assertThat(found.getRecipientId()).isEqualTo(9);
        assertThat(found.getAmount()).isEqualTo(5_000);
        assertThat(found.getMessage()).isEqualTo("응원");
        assertThat(found.getStatus()).isEqualTo(DonationOrderStatus.PENDING);
    }

    @Test
    void otherMembersOrderLooksLikeAMissingOrder() {
        UUID orderId = append();

        assertThat(repository.findByOrderIdAndDonor(orderId, DONOR + 1)).isEmpty();
        assertThat(repository.findByOrderIdAndDonor(UUID.randomUUID(), DONOR)).isEmpty();
    }

    @Test
    void findsTheOrderByDonorAndClientRequestId() {
        UUID orderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        inTransaction(() -> repository.append(order(orderId, requestId, DONOR)));

        assertThat(repository.findByDonorAndClientRequestId(DONOR, requestId)).get()
                .extracting(DonationOrder::getOrderId).isEqualTo(orderId);
        assertThat(repository.findByDonorAndClientRequestId(DONOR + 1, requestId)).isEmpty();
    }

    @Test
    void onlyTheIdempotencyKeyViolationIsADuplicateRequest() { // DN-D023 (4)
        UUID requestId = UUID.randomUUID();
        inTransaction(() -> repository.append(order(UUID.randomUUID(), requestId, DONOR)));

        assertThatThrownBy(() -> inTransaction(() -> repository.append(order(UUID.randomUUID(), requestId, DONOR))))
                .isInstanceOf(DuplicateDonationRequestException.class);
    }

    @Test
    void otherUniqueAndCheckViolationsAreNotADuplicateRequest() { // DN-D023 (4)
        UUID orderId = append();

        assertThatThrownBy(() -> inTransaction(() -> repository.append(order(orderId, UUID.randomUUID(), DONOR))))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.execute("ALTER TABLE donation_orders ADD CONSTRAINT test_reject CHECK (donor_id <> 77)");
        try {
            assertThatThrownBy(() -> inTransaction(
                    () -> repository.append(order(UUID.randomUUID(), UUID.randomUUID(), 77))))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("ALTER TABLE donation_orders DROP CONSTRAINT test_reject");
        }
    }

    @Test
    void cancelsAPendingOrderUntilJustBeforeItExpires() { // DN-T007, DN-T042
        UUID orderId = append();
        Instant lastMoment = EXPIRES.minusNanos(1_000);

        assertThat(inTransaction(() -> repository.cancelPending(orderId, DONOR, lastMoment))).isTrue();

        assertThat(storedStatus(orderId)).isEqualTo("CANCELED");
        assertThat(stored("updated_at", orderId)).isEqualTo(lastMoment);
        assertThat(inTransaction(() -> repository.cancelPending(orderId, DONOR, lastMoment))).as("두 번째").isFalse();
    }

    @Test
    void readsTheNewStatusInTheSameTransactionAfterCancelling() {
        UUID orderId = append();

        DonationOrderStatus status = inTransaction(() -> {
            repository.findByOrderIdAndDonor(orderId, DONOR); // 1차 캐시에 PENDING을 올려 둔다
            repository.cancelPending(orderId, DONOR, NOW);
            return repository.findByOrderIdAndDonor(orderId, DONOR).orElseThrow().getStatus();
        });

        assertThat(status).isEqualTo(DonationOrderStatus.CANCELED);
    }

    @Test
    void doesNotCancelFromTheExpiryInstantOrForAnotherMember() { // DN-T006, DN-T042
        UUID orderId = append();

        assertThat(inTransaction(() -> repository.cancelPending(orderId, DONOR, EXPIRES))).isFalse();
        assertThat(inTransaction(() -> repository.cancelPending(orderId, DONOR + 1, NOW))).isFalse();

        assertThat(storedStatus(orderId)).isEqualTo("PENDING");
    }

    @ParameterizedTest
    @EnumSource(value = DonationOrderStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "PENDING")
    void doesNotCancelOrdersInOtherStatuses(DonationOrderStatus status) { // DN-T007
        UUID orderId = append();
        jdbc.update("UPDATE donation_orders SET status = ? WHERE order_id = ?", status.name(), orderId);

        assertThat(inTransaction(() -> repository.cancelPending(orderId, DONOR, NOW))).isFalse();

        assertThat(storedStatus(orderId)).isEqualTo(status.name());
    }

    @Test
    void writesNeedTheCallersTransaction() {
        assertThatThrownBy(() -> repository.append(order(UUID.randomUUID(), UUID.randomUUID(), DONOR)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.cancelPending(UUID.randomUUID(), DONOR, NOW))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
