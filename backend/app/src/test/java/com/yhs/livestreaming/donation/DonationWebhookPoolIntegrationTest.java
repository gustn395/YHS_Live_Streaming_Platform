package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.donation.app.DonationLookupRequestService;
import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DonationWebhookProperties;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T069: Webhook이 몰려 한도까지 DB 연결을 쥐고 기다려도 결제는 남은 연결로 끝난다(DN-D060). 풀은 운영과 같은 HikariCP 기본 크기고,
 * 시간이 아니라 PostgreSQL의 잠금 대기와 풀의 사용 수로 상태를 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import({DonationConfirmIntegrationTest.StubGatewayConfiguration.class,
        DonationWebhookPoolIntegrationTest.PatientWebhookConfiguration.class})
class DonationWebhookPoolIntegrationTest {

    private static final int POOL_SIZE = 10;
    private static final int LIMIT = 2;
    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final String WEBHOOK = "/api/v1/donations/webhooks/toss";
    private static final String ORDERS = "/api/v1/donations/orders";

    /** 결제를 확인하는 동안 Webhook의 5초 제한이 먼저 끝나지 않게, 이 테스트에서만 트랜잭션 제한 시간을 늘린다. 한도는 기본값 그대로다. */
    @TestConfiguration
    static class PatientWebhookConfiguration {
        @Bean
        @Primary
        DonationLookupRequestService patientLookupRequestService(DonationOrderRepository orders,
                DonationWebhookProperties properties, PlatformTransactionManager transactions, Clock clock) {
            return new DonationLookupRequestService(orders, properties, new PlatformTransactionManager() {
                @Override
                public TransactionStatus getTransaction(TransactionDefinition definition) {
                    DefaultTransactionDefinition patient = new DefaultTransactionDefinition(definition);
                    patient.setTimeout((int) WAIT.multipliedBy(6).toSeconds());
                    return transactions.getTransaction(patient);
                }

                @Override
                public void commit(TransactionStatus status) {
                    transactions.commit(status);
                }

                @Override
                public void rollback(TransactionStatus status) {
                    transactions.rollback(status);
                }
            }, clock);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private final ExecutorService pool = Executors.newCachedThreadPool();
    private DonationFixtures fixtures;
    private String csrf;
    private long donor;
    private long owner;
    private long broadcast;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        fixtures = new DonationFixtures(jdbc);
        csrf = RealCsrf.issue(mockMvc);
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

    private String notice() {
        UUID id = fixtures.order(donor, owner, broadcast, UUID.randomUUID(), "COMPLETED");
        jdbc.update("UPDATE donation_orders SET payment_key = ? WHERE order_id = ?", "tgen_" + id, id);
        return """
                {"eventType":"PAYMENT_STATUS_CHANGED","data":{"orderId":"%s","paymentKey":"tgen_%s","status":"CANCELED"}}"""
                .formatted(id, id);
    }

    private Future<MockHttpServletResponse> send(String notice) {
        return pool.submit(() -> mockMvc.perform(post(WEBHOOK).contentType(MediaType.APPLICATION_JSON).content(notice))
                .andReturn().getResponse());
    }

    /** 주문 행의 잠금을 기다리는 Webhook UPDATE의 수. */
    private int waitingWebhooks() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
                + "AND wait_event_type = 'Lock' AND query LIKE '%SET webhook_receipt_no%'", Integer.class);
    }

    private void awaitWaitingWebhooks() {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (waitingWebhooks() < LIMIT) {
            assertThat(System.nanoTime()).as("Webhook %d건이 잠금에서 기다려야 한다", LIMIT).isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    private void assertStillOccupied(HikariDataSource hikari, List<Future<MockHttpServletResponse>> waiting) {
        assertThat(waitingWebhooks()).as("잠금을 기다리는 Webhook").isEqualTo(LIMIT);
        assertThat(waiting).noneMatch(Future::isDone);
        assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).as("잠근 연결과 Webhook의 연결")
                .isGreaterThanOrEqualTo(1 + LIMIT);
    }

    private String pay(String path, String body, int expected) throws Exception {
        return pool.submit(() -> mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(member(donor)).with(RealCsrf.token(csrf))).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString()).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    @Test
    void paymentsFinishWhileWebhooksHoldTheirConnections() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        assertThat(hikari.getMaximumPoolSize()).as("운영과 같은 기본 풀 크기").isEqualTo(POOL_SIZE);
        List<String> notices = IntStream.range(0, POOL_SIZE).mapToObj(i -> notice()).toList();
        List<Future<MockHttpServletResponse>> waiting = new ArrayList<>();

        try (Connection locker = dataSource.getConnection()) {
            locker.setAutoCommit(false);
            try (PreparedStatement lock = locker.prepareStatement("SELECT 1 FROM donation_orders FOR UPDATE")) {
                lock.executeQuery();
            }
            try {
                notices.subList(0, LIMIT).forEach(notice -> waiting.add(send(notice)));
                awaitWaitingWebhooks();

                // 풀 크기만큼 몰려도 나머지는 연결을 기다리지 않고 바로 거부된다
                for (Future<MockHttpServletResponse> rejected : notices.subList(LIMIT, POOL_SIZE).stream().map(this::send).toList()) {
                    MockHttpServletResponse response = rejected.get(WAIT.toSeconds(), TimeUnit.SECONDS);
                    assertThat(response.getStatus()).isEqualTo(503);
                    assertThat(response.getContentAsString()).isEmpty();
                }
                assertStillOccupied(hikari, waiting);

                String created = pay(ORDERS, "{\"broadcastId\":" + broadcast + ",\"amount\":5000,\"message\":null,"
                        + "\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"expectedMemberId\":" + donor + "}", 201);
                String orderId = JsonPath.read(created, "$.orderId");
                String confirmed = pay(ORDERS + "/" + orderId + "/confirm",
                        "{\"paymentKey\":\"tgen_paid\",\"amount\":5000}", 200);

                assertThat(JsonPath.<String>read(confirmed, "$.status")).isEqualTo("COMPLETED");
                assertThat(fixtures.row(UUID.fromString(orderId))).containsEntry("status", "COMPLETED");
                assertStillOccupied(hikari, waiting); // 결제가 끝날 때까지 Webhook이 연결을 쥐고 있었다
            } finally {
                locker.rollback();
            }
        }

        for (Future<MockHttpServletResponse> stored : waiting) {
            assertThat(stored.get(WAIT.toSeconds(), TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM donation_orders WHERE webhook_receipt_no > 0", Integer.class))
                .as("거부된 알림은 예약하지 않았다").isEqualTo(LIMIT);
    }
}
