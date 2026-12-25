package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.donation.app.DonationSettlementService;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import testsupport.AppIntegrationTest;

/** DN-T025: 실제 앱에서 확정한 후원이 전용 스레드를 거쳐 소비자 대역에 전달되고 SENT가 된다. 실제 Chat 구현체의 연결은 CH-W13이 검증한다. */
@SpringBootTest(properties = {"donation.outbox.enabled=true", "donation.outbox.interval=50ms"})
@AppIntegrationTest
@Import(DonationOutboxDispatchIntegrationTest.StubConsumerConfiguration.class)
class DonationOutboxDispatchIntegrationTest {

    private static final BlockingQueue<Delivery> DELIVERIES = new LinkedBlockingQueue<>();

    private record Delivery(DonationCompletedEvent event, String thread) {
    }

    @TestConfiguration
    static class StubConsumerConfiguration {
        @Bean
        @Primary
        DonationCompletedConsumer stubDonationConsumer() {
            return event -> {
                DELIVERIES.add(new Delivery(event, Thread.currentThread().getName()));
                return DonationDeliveryResult.CREATED;
            };
        }
    }

    @Autowired
    private DonationSettlementService settlement;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        new DonationFixtures(jdbc).cleanUp();
    }

    @Test
    void aSettledDonationReachesTheConsumerAndBecomesSent() throws Exception {
        DonationFixtures fixtures = new DonationFixtures(jdbc);
        long donor = fixtures.member("ACTIVE");
        long owner = fixtures.member("ACTIVE");
        long broadcast = fixtures.broadcast(owner, "LIVE");
        UUID orderId = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), "APPROVING");
        String key = "tgen_" + UUID.randomUUID();
        jdbc.update("UPDATE donation_orders SET payment_key = ? WHERE order_id = ?", key, orderId);

        settlement.settleApproved(orderId, new GatewayPayment(key, orderId.toString(), GatewayPaymentStatus.DONE,
                5_000, "KRW", 5_000L, Instant.now(), true));

        Delivery delivery = DELIVERIES.poll(10, TimeUnit.SECONDS);
        assertThat(delivery).isNotNull();
        assertThat(delivery.thread()).startsWith("donation-outbox-");
        assertThat(delivery.event()).satisfies(event -> {
            assertThat(event.orderId()).isEqualTo(orderId);
            assertThat(event.broadcastId()).isEqualTo(broadcast);
            assertThat(event.donorId()).isEqualTo(donor);
            assertThat(event.recipientId()).isEqualTo(owner);
            assertThat(event.amount()).isEqualTo(5_000);
            assertThat(event.message()).isNull();
        });
        assertThat(statusWithin(Duration.ofSeconds(10))).isEqualTo("SENT");
        assertThat(DELIVERIES).isEmpty();
    }

    /** 결과는 소비자가 끝난 뒤 별도 트랜잭션으로 저장되므로 잠깐 기다린다. */
    private String statusWithin(Duration limit) throws InterruptedException {
        long deadline = System.nanoTime() + limit.toNanos();
        String status;
        do {
            status = jdbc.queryForObject("SELECT status FROM donation_outbox", String.class);
            if (!"PENDING".equals(status)) {
                return status;
            }
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);
        return status;
    }
}
