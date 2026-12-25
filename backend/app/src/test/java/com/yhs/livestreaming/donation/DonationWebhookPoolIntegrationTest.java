package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.donation.app.DonationLookupRequestService;
import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DonationWebhookProperties;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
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
 * DN-T069: Webhook이 몰려 한도까지 DB 연결을 쥐고 기다려도, 공개 합계(DN-D059)까지 한도만큼 겹쳐도 결제는 남은 연결로 끝난다(DN-D060). 풀은 운영과 같은
 * HikariCP 기본 크기다. 행을 잠그는 연결은 풀 밖에서 따로 열어 요청이 쥔 연결과 섞이지 않고, 시간이 아니라 PostgreSQL이 알려 주는 연결(PID)별 상태로
 * 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import({DonationSummaryLimitIntegrationTest.Doubles.class,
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
    private DonationSummaryLimitIntegrationTest.HoldingRepository summaries;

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
    private HikariDataSource hikari;
    private Connection locker;
    private int lockerPid;

    @BeforeEach
    void setUp() throws Exception {
        gateway.reset();
        fixtures = new DonationFixtures(jdbc);
        csrf = RealCsrf.issue(mockMvc);
        donor = fixtures.member("ACTIVE");
        owner = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(owner, "LIVE");
        summaries.holders.clear();
        hikari = dataSource.unwrap(HikariDataSource.class);
        assertThat(hikari.getMaximumPoolSize()).as("운영과 같은 기본 풀 크기").isEqualTo(POOL_SIZE);
        locker = DriverManager.getConnection(hikari.getJdbcUrl(), hikari.getUsername(), hikari.getPassword());
        locker.setAutoCommit(false);
        try (Statement statement = locker.createStatement(); ResultSet pid = statement.executeQuery(
                "SELECT pg_backend_pid()")) {
            pid.next();
            lockerPid = pid.getInt(1);
        }
    }

    @AfterEach
    void cleanUp() throws Exception {
        locker.close(); // 커밋하지 않은 잠금도 함께 풀린다
        releaseSummaries();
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

    private Future<MockHttpServletResponse> requestSummary() {
        return pool.submit(() -> mockMvc.perform(get("/api/v1/broadcasts/" + broadcast + "/donations/summary"))
                .andReturn().getResponse());
    }

    private void releaseSummaries() {
        CountDownLatch hold = summaries.hold;
        summaries.hold = null;
        if (hold != null) {
            hold.countDown();
        }
    }

    private void lockOrders() throws Exception {
        try (Statement statement = locker.createStatement()) {
            statement.execute("SELECT 1 FROM donation_orders FOR UPDATE");
        }
    }

    /** 잠금용 연결 때문에 기다리는 Webhook UPDATE의 연결. */
    private List<Integer> waitingWebhooks() {
        return jdbc.queryForList("SELECT pid FROM pg_stat_activity WHERE datname = current_database() "
                + "AND wait_event_type = 'Lock' AND query LIKE '%SET webhook_receipt_no%' "
                + "AND ? = ANY(pg_blocking_pids(pid)) ORDER BY pid", Integer.class, lockerPid);
    }

    /** 한도만큼 보낸 Webhook이 모두 연결을 쥐고 잠금을 기다릴 때까지 기다린다. */
    private List<Integer> occupyWithWebhooks(List<String> notices, List<Future<MockHttpServletResponse>> sent) {
        notices.forEach(notice -> sent.add(send(notice)));
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (waitingWebhooks().size() < LIMIT) {
            assertThat(System.nanoTime()).as("Webhook %d건이 잠금에서 기다려야 한다", LIMIT).isLessThan(deadline);
            Thread.onSpinWait();
        }
        return waitingWebhooks();
    }

    /** 한도만큼 보낸 합계가 집계를 마치고 트랜잭션을 연 채 멈출 때까지 기다린다. */
    private List<Integer> occupyWithSummaries(List<Future<MockHttpServletResponse>> sent) throws Exception {
        summaries.hold = new CountDownLatch(1);
        List<Integer> pids = new ArrayList<>();
        for (int i = 0; i < LIMIT; i++) {
            sent.add(requestSummary());
        }
        for (int i = 0; i < LIMIT; i++) {
            pids.add(summaries.holders.poll(WAIT.toSeconds(), TimeUnit.SECONDS));
        }
        return pids;
    }

    /** 요청들이 처음에 쥔 바로 그 연결을 아직 쥐고 있고, 잠금용 연결은 여기에 들어 있지 않다. */
    private void assertStillOccupied(List<Integer> webhookPids, List<Integer> summaryPids,
                                     List<Future<MockHttpServletResponse>> sent) {
        List<Integer> held = Stream.concat(webhookPids.stream(), summaryPids.stream()).toList();
        assertThat(held).hasSize(sent.size()).doesNotContainNull().doesNotHaveDuplicates().doesNotContain(lockerPid);
        assertThat(sent).noneMatch(Future::isDone);
        assertThat(waitingWebhooks()).as("잠금을 기다리는 Webhook").isEqualTo(webhookPids);
        for (int pid : summaryPids) {
            assertThat(jdbc.queryForObject("SELECT state FROM pg_stat_activity WHERE pid = ?", String.class, pid))
                    .as("멈춘 합계").isEqualTo("idle in transaction");
        }
        assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).as("풀에서 쓰는 연결(잠금용은 풀 밖)")
                .isGreaterThanOrEqualTo(held.size());
    }

    private static MockHttpServletResponse soon(Future<MockHttpServletResponse> response) throws Exception {
        return response.get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    private static void assertAllOk(List<Future<MockHttpServletResponse>> responses) throws Exception {
        for (Future<MockHttpServletResponse> response : responses) {
            assertThat(soon(response).getStatus()).isEqualTo(200);
        }
    }

    private void assertWebhooksRejected(List<String> notices) throws Exception {
        for (Future<MockHttpServletResponse> rejected : notices.stream().map(this::send).toList()) {
            assertThat(soon(rejected).getStatus()).isEqualTo(503);
            assertThat(soon(rejected).getContentAsString()).isEmpty();
        }
    }

    private void assertSummariesRejected(int count) throws Exception {
        for (Future<MockHttpServletResponse> rejected : Stream.generate(this::requestSummary).limit(count).toList()) {
            assertThat(soon(rejected).getStatus()).isEqualTo(503);
            assertThat(JsonPath.<String>read(soon(rejected).getContentAsString(), "$.code"))
                    .isEqualTo("DONATION_SUMMARY_BUSY");
        }
    }

    private String pay(String path, String body, int expected) throws Exception {
        return pool.submit(() -> mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(member(donor)).with(RealCsrf.token(csrf))).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString()).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    /** 다른 주문을 만들고 승인까지 끝낸다. */
    private void createAndConfirmAnOrder() throws Exception {
        String created = pay(ORDERS, "{\"broadcastId\":" + broadcast + ",\"amount\":5000,\"message\":null,"
                + "\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"expectedMemberId\":" + donor + "}", 201);
        String orderId = JsonPath.read(created, "$.orderId");
        String confirmed = pay(ORDERS + "/" + orderId + "/confirm",
                "{\"paymentKey\":\"tgen_paid\",\"amount\":5000}", 200);
        assertThat(JsonPath.<String>read(confirmed, "$.status")).isEqualTo("COMPLETED");
        assertThat(fixtures.row(UUID.fromString(orderId))).containsEntry("status", "COMPLETED");
    }

    private List<String> notices(int count) {
        return Stream.generate(this::notice).limit(count).toList();
    }

    private int requestedOrders() {
        return jdbc.queryForObject("SELECT count(*) FROM donation_orders WHERE webhook_receipt_no > 0", Integer.class);
    }

    @Test
    void paymentsFinishWhileWebhooksHoldTheirConnections() throws Exception {
        List<String> notices = notices(POOL_SIZE);
        List<Future<MockHttpServletResponse>> webhooks = new ArrayList<>();
        lockOrders();
        List<Integer> webhookPids = occupyWithWebhooks(notices.subList(0, LIMIT), webhooks);

        // 풀 크기만큼 몰려도 나머지는 연결을 기다리지 않고 바로 거부된다
        assertWebhooksRejected(notices.subList(LIMIT, POOL_SIZE));
        createAndConfirmAnOrder();
        assertStillOccupied(webhookPids, List.of(), webhooks); // 결제가 끝날 때까지 Webhook이 연결을 쥐고 있었다

        locker.rollback();
        assertAllOk(webhooks);
        assertThat(requestedOrders()).as("거부된 알림은 예약하지 않았다").isEqualTo(LIMIT);
    }

    /** 두 제한은 따로다. 한쪽이 가득 차도 다른 쪽은 자기 한도까지 받고, 둘 다 차면 요청 4건이 풀의 연결 4개를 쥔다. */
    @Test
    void webhooksAndSummariesAreLimitedSeparatelyAndLeaveRoomForPayments() throws Exception {
        List<String> notices = notices(POOL_SIZE);
        List<Future<MockHttpServletResponse>> webhooks = new ArrayList<>();
        List<Future<MockHttpServletResponse>> held = new ArrayList<>();
        lockOrders();
        List<Integer> webhookPids = occupyWithWebhooks(notices.subList(0, LIMIT), webhooks);
        List<Integer> summaryPids = occupyWithSummaries(held); // Webhook이 가득 차 있어도 2건을 받는다
        List<Future<MockHttpServletResponse>> all = Stream.concat(webhooks.stream(), held.stream()).toList();
        assertStillOccupied(webhookPids, summaryPids, all);

        assertWebhooksRejected(notices.subList(LIMIT, POOL_SIZE - 1));
        assertSummariesRejected(POOL_SIZE);
        createAndConfirmAnOrder();
        assertStillOccupied(webhookPids, summaryPids, all); // 결제가 끝날 때까지 4건이 같은 연결을 쥐고 있었다

        // Webhook만 풀리면 Webhook만 다시 받는다
        locker.rollback();
        assertAllOk(webhooks);
        assertThat(soon(send(notices.get(POOL_SIZE - 1))).getStatus()).isEqualTo(200);
        assertSummariesRejected(1);
        assertThat(requestedOrders()).as("거부된 알림은 예약하지 않았다").isEqualTo(LIMIT + 1);

        releaseSummaries();
        assertAllOk(held);
        assertThat(soon(requestSummary()).getStatus()).isEqualTo(200);
    }
}
