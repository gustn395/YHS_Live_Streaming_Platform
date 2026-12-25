package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.donation.app.DonationCursor;
import com.yhs.livestreaming.donation.app.DonationSummary;
import com.yhs.livestreaming.donation.app.PublicDonation;
import com.yhs.livestreaming.donation.app.PublicDonationRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * DN-T068의 실제 커넥션 풀 회귀(DN-D059). 합계 요청이 풀 크기보다 많이 겹쳐도 결제와 목록이 커넥션을 얻는지 본다. 집계는 실제로 실행한 뒤 트랜잭션을 연
 * 채로 멈춰 커넥션을 쥐게 한다. 처리량은 재지 않는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(DonationSummaryLimitIntegrationTest.Doubles.class)
class DonationSummaryLimitIntegrationTest {

    private static final int LIMIT = 2;
    private static final int REQUESTS = 12;
    /** 풀의 커넥션 대기(30초)보다 짧아, 커넥션을 기다리면 실패한다. */
    private static final Duration WAIT = Duration.ofSeconds(10);

    @TestConfiguration
    static class Doubles {
        @Bean
        @Primary
        StubPaymentGateway stubPaymentGateway() {
            return new StubPaymentGateway();
        }

        @Bean
        @Primary
        HoldingRepository holdingRepository(
                @Qualifier("publicDonationRepositoryAdapter") PublicDonationRepository real, JdbcTemplate jdbc) {
            return new HoldingRepository(real, jdbc);
        }
    }

    /** 실제 저장소. {@code hold}가 있으면 집계를 마친 뒤 자기 DB 연결의 PID를 알리고 멈춘다. */
    static class HoldingRepository implements PublicDonationRepository {

        final BlockingQueue<Integer> holders = new LinkedBlockingQueue<>();
        volatile CountDownLatch hold;
        private final PublicDonationRepository real;
        private final JdbcTemplate jdbc;

        HoldingRepository(PublicDonationRepository real, JdbcTemplate jdbc) {
            this.real = real;
            this.jdbc = jdbc;
        }

        @Override
        public List<PublicDonation> findPage(long broadcastId, DonationCursor after, int limit) {
            return real.findPage(broadcastId, after, limit);
        }

        @Override
        public DonationSummary summarize(long broadcastId) {
            DonationSummary summary = real.summarize(broadcastId);
            CountDownLatch latch = hold;
            if (latch != null) {
                holders.add(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                try {
                    latch.await();
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
            }
            return summary;
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private HoldingRepository repository;

    @Autowired
    private StubPaymentGateway gateway;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private final ExecutorService pool = Executors.newFixedThreadPool(REQUESTS + 1);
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
        repository.holders.clear();
        repository.hold = new CountDownLatch(1);
    }

    @AfterEach
    void cleanUp() throws Exception {
        release();
        pool.shutdown();
        assertThat(pool.awaitTermination(40, TimeUnit.SECONDS)).isTrue();
        fixtures.cleanUp();
    }

    private void release() {
        CountDownLatch latch = repository.hold;
        repository.hold = null;
        if (latch != null) {
            latch.countDown();
        }
    }

    private MockHttpServletResponse summary(long broadcastId) throws Exception {
        return mockMvc.perform(get("/api/v1/broadcasts/" + broadcastId + "/donations/summary")).andReturn()
                .getResponse();
    }

    /** 커넥션을 얻지 못하고 기다리면 {@link #WAIT} 뒤에 실패한다. */
    private <T> T soon(Callable<T> work) throws Exception {
        return pool.submit(work).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    /** 합계 {@value #LIMIT}건이 서로 다른 커넥션에서 트랜잭션을 연 채 멈춰 있는지 PostgreSQL에서 확인한다. */
    private void assertHoldingConnections() throws Exception {
        List<Integer> pids = new ArrayList<>();
        for (int i = 0; i < LIMIT; i++) {
            Integer pid = repository.holders.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertThat(pid).isNotNull();
            pids.add(pid);
        }
        assertThat(pids).doesNotHaveDuplicates();
        for (int pid : pids) {
            assertThat(soon(() -> jdbc.queryForObject("SELECT state FROM pg_stat_activity WHERE pid = ?", String.class,
                    pid))).isEqualTo("idle in transaction");
        }
    }

    @Test
    void excessSummariesLeaveConnectionsForPaymentsAndTheList() throws Exception {
        assertThat(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize()).isEqualTo(10).isLessThan(REQUESTS);
        ExecutorCompletionService<MockHttpServletResponse> summaries = new ExecutorCompletionService<>(pool);
        for (int i = 0; i < REQUESTS; i++) {
            summaries.submit(() -> summary(broadcast));
        }

        // 한도를 넘은 요청은 멈춘 합계를 기다리지 않고 바로 거부된다
        for (int i = 0; i < REQUESTS - LIMIT; i++) {
            Future<MockHttpServletResponse> done = summaries.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertThat(done).as("거부 응답 %d", i + 1).isNotNull();
            assertThat(done.get().getStatus()).isEqualTo(503);
            assertThat(done.get().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            assertThat(JsonPath.<String>read(done.get().getContentAsString(), "$.code"))
                    .isEqualTo("DONATION_SUMMARY_BUSY");
        }
        assertHoldingConnections();

        // 주문 생성 → 결제 승인 → 목록
        String created = soon(() -> mockMvc.perform(post("/api/v1/donations/orders")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"broadcastId\":" + broadcast
                                + ",\"amount\":5000,\"clientRequestId\":\"" + UUID.randomUUID()
                                + "\",\"expectedMemberId\":" + donor + "}")
                        .with(member(donor)).with(RealCsrf.token(csrf)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String orderId = JsonPath.read(created, "$.orderId");
        soon(() -> mockMvc.perform(post("/api/v1/donations/orders/" + orderId + "/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentKey\":\"tgen_" + UUID.randomUUID() + "\",\"amount\":5000}")
                        .with(member(donor)).with(RealCsrf.token(csrf)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED")));
        soon(() -> mockMvc.perform(get("/api/v1/broadcasts/" + broadcast + "/donations"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)));
        assertThat(repository.holders).as("한도를 넘어 집계한 요청").isEmpty();

        // 멈췄던 합계가 끝나면 다시 받는다
        release();
        for (int i = 0; i < LIMIT; i++) {
            Future<MockHttpServletResponse> done = summaries.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertThat(done).isNotNull();
            assertThat(done.get().getStatus()).isEqualTo(200);
        }
        mockMvc.perform(get("/api/v1/broadcasts/" + broadcast + "/donations/summary")).andExpect(status().isOk())
                .andExpect(content().json("{\"totalAmount\":5000,\"donationCount\":1}"));
    }

    @Test
    void theLimitIsSharedByAllBroadcasts() throws Exception {
        long other = fixtures.broadcast(owner, "LIVE");
        for (int i = 0; i < LIMIT; i++) {
            pool.submit(() -> summary(broadcast));
        }
        assertHoldingConnections();

        assertThat(soon(() -> summary(other)).getStatus()).isEqualTo(503);
    }
}
