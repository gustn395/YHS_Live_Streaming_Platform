package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static testsupport.TestAuthentications.member;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.LiveStreamingApplication;
import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import testsupport.RealCsrf;
import testsupport.RedisTestcontainersConfiguration;

/**
 * DN-T016·T055: 앱을 닫고 같은 DB로 다시 띄우면 실제 스케줄러가 끝나지 않은 거래와 전달을 이어받는다(DN-D063). 두 번째 앱에서는 테스트가 서비스를 직접
 * 부르지 않는다. 정상 종료를 거치므로 프로세스 강제 종료는 재현하지 않는다.
 */
class DonationRestartIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String ORDERS = "/api/v1/donations/orders";

    /** 앱 밖에 처리 사실을 남기는 소비자 대역. 재시작해도 이미 처리한 이벤트를 안다. */
    private static final class DurableConsumer implements DonationCompletedConsumer {

        private record Handled(UUID orderId, DonationDeliveryResult result) {
        }

        private final Set<UUID> processed = ConcurrentHashMap.newKeySet();
        private final List<Handled> handled = new CopyOnWriteArrayList<>();
        /** 이 주문은 처리한 뒤 결과를 돌려주지 않는다. */
        private volatile UUID holdAfterProcessing;

        @Override
        public DonationDeliveryResult consume(DonationCompletedEvent event) {
            DonationDeliveryResult result = processed.add(event.orderId()) ? DonationDeliveryResult.CREATED
                    : DonationDeliveryResult.ALREADY_EXISTS;
            handled.add(new Handled(event.orderId(), result));
            if (event.orderId().equals(holdAfterProcessing)) {
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("앱이 종료되어 결과를 돌려주지 못했다", stopped);
                }
            }
            return result;
        }

        private List<DonationDeliveryResult> resultsOf(UUID orderId) {
            return handled.stream().filter(one -> one.orderId().equals(orderId)).map(Handled::result).toList();
        }
    }

    /** {@code @SpringBootTest} 없이 띄우면 클래스패스의 다른 테스트 설정까지 스캔하므로 운영 클래스만 남긴다. */
    private static final class ProductionOnly extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().getPath().contains("/classes/java/test/");
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ProductionOnly;
        }

        @Override
        public int hashCode() {
            return ProductionOnly.class.hashCode();
        }
    }

    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    private final GenericContainer<?> redis = new GenericContainer<>(RedisTestcontainersConfiguration.IMAGE)
            .withExposedPorts(6379);
    private final TossHttpStub toss = new TossHttpStub();
    private final DurableConsumer consumer = new DurableConsumer();
    private ConfigurableApplicationContext app;
    private JdbcTemplate jdbc;
    private MockMvc mockMvc;
    private String csrf;
    private long donor;
    private long broadcast;

    @BeforeEach
    void startContainers() {
        Stream.of(postgres, redis).parallel().forEach(GenericContainer::start);
        jdbc = new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword()));
    }

    @AfterEach
    void stopAll() {
        if (app != null) {
            app.close();
        }
        toss.close();
        redis.stop();
        postgres.stop();
    }

    private ConfigurableApplicationContext start(boolean reconciliation) {
        return new SpringApplicationBuilder(LiveStreamingApplication.class).profiles("test")
                .initializers(context -> {
                    context.getBeanFactory().registerSingleton("productionOnly", new ProductionOnly());
                    ((GenericApplicationContext) context).registerBean("durableConsumer", DonationCompletedConsumer.class,
                            () -> consumer, definition -> definition.setPrimary(true));
                })
                .run("--server.port=0", "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--spring.data.redis.host=" + redis.getHost(),
                        "--spring.data.redis.port=" + redis.getMappedPort(6379),
                        "--toss.payments.base-url=" + toss.url(), "--donation.outbox.enabled=true",
                        "--donation.outbox.interval=50ms", "--donation.outbox.initial-backoff=1s",
                        "--donation.reconciliation.interval=100ms",
                        "--donation.reconciliation.enabled=" + reconciliation);
    }

    private record Order(UUID orderId, String key) {
    }

    private Order order() throws Exception {
        MockHttpServletResponse created = send(ORDERS, "{\"broadcastId\":" + broadcast
                + ",\"amount\":5000,\"clientRequestId\":\"" + UUID.randomUUID() + "\",\"expectedMemberId\":" + donor + "}");
        assertThat(created.getStatus()).isEqualTo(201);
        return new Order(UUID.fromString(JsonPath.read(created.getContentAsString(), "$.orderId")),
                "tgen_" + UUID.randomUUID());
    }

    private MockHttpServletResponse send(String path, String body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body).with(member(donor))
                .with(RealCsrf.token(csrf))).andReturn().getResponse();
    }

    private static TossHttpStub.Reply payment(Order order, String status, long balance) {
        return TossHttpStub.payment(order.key(), order.orderId(), status, 5_000, balance);
    }

    /** 승인을 요청하고 응답의 상태를 확인한다. 조회 응답은 정상 결제다. */
    private void confirm(Order order, TossHttpStub.Reply approval, String expected) throws Exception {
        toss.approvals.put(order.key(), approval);
        toss.lookups.put(order.key(), payment(order, "DONE", 5_000));
        MockHttpServletResponse response = send(ORDERS + "/" + order.orderId() + "/confirm",
                "{\"paymentKey\":\"" + order.key() + "\",\"amount\":5000}");
        assertThat(JsonPath.<String>read(response.getContentAsString(), "$.status")).isEqualTo(expected);
    }

    private Order completed() throws Exception {
        Order order = order();
        confirm(order, payment(order, "DONE", 5_000), "COMPLETED");
        return order;
    }

    private Map<String, Object> state(Order order) {
        return jdbc.queryForMap("SELECT status, unknown_since, next_lookup_at, webhook_first_received_at FROM donation_orders "
                + "WHERE order_id = ?", order.orderId());
    }

    private Map<String, Object> outbox(Order order) {
        return jdbc.queryForMap("SELECT x.status, x.attempt_count FROM donation_outbox x JOIN donations d "
                + "ON d.id = x.donation_id JOIN donation_orders o ON o.id = d.order_id WHERE o.order_id = ?", order.orderId());
    }

    private int donations(Order order) {
        return jdbc.queryForObject("SELECT count(*) FROM donations d JOIN donation_orders o ON o.id = d.order_id "
                + "WHERE o.order_id = ?", Integer.class, order.orderId());
    }

    @Test
    void theNextStartFinishesWhatTheLastOneLeft() throws Exception {
        app = start(false);
        mockMvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) app)
                .apply(springSecurity()).<DefaultMockMvcBuilder>build();
        csrf = RealCsrf.issue(mockMvc);
        DonationFixtures fixtures = new DonationFixtures(jdbc);
        donor = fixtures.member("ACTIVE");
        broadcast = fixtures.broadcast(fixtures.member("ACTIVE"), "LIVE");

        // 다른 주문의 결제를 내 대사가 조회를 멈춘 주문(DN-D041). 나중에 조회하면 완료될 수 있게 두어 다시 조회했는지 드러나게 한다
        Order stopped = order();
        confirm(stopped, TossHttpStub.NO_RESPONSE, "UNKNOWN");
        toss.lookups.put(stopped.key(), TossHttpStub.payment(stopped.key(), UUID.randomUUID(), "DONE", 5_000, 5_000));
        app.getBean(DonationReconciliationService.class).reconcile();
        toss.lookups.put(stopped.key(), payment(stopped, "DONE", 5_000));

        Order unknown = order();
        confirm(unknown, TossHttpStub.NO_RESPONSE, "UNKNOWN");

        Order approving = order();
        jdbc.execute("ALTER TABLE donation_outbox ADD CONSTRAINT test_reject CHECK (false) NOT VALID");
        confirm(approving, payment(approving, "DONE", 5_000), "APPROVING");
        jdbc.execute("ALTER TABLE donation_outbox DROP CONSTRAINT test_reject");

        Order reserved = completed();
        await().atMost(WAIT).until(() -> outbox(reserved).get("status").equals("SENT"));
        toss.lookups.put(reserved.key(), payment(reserved, "CANCELED", 0));
        assertThat(send("/api/v1/donations/webhooks/toss", "{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":{\"orderId\":\""
                + reserved.orderId() + "\",\"paymentKey\":\"" + reserved.key() + "\",\"status\":\"CANCELED\"}}").getStatus())
                .isEqualTo(200);

        Order processed = order();
        consumer.holdAfterProcessing = processed.orderId();
        confirm(processed, payment(processed, "DONE", 5_000), "COMPLETED");
        await().atMost(WAIT).until(() -> consumer.processed.contains(processed.orderId()));
        Order waiting = completed(); // 전달 스레드가 앞의 이벤트에 묶여 있어 전달되지 않는다

        app.close();
        consumer.holdAfterProcessing = null;

        // 종료하면서 처리된 것이 없고, 할 일이 모두 DB에 남아 있다
        assertThat(state(stopped)).containsEntry("status", "UNKNOWN").containsEntry("next_lookup_at", null)
                .doesNotContainEntry("unknown_since", null);
        assertThat(state(unknown)).containsEntry("status", "UNKNOWN").doesNotContainEntry("next_lookup_at", null);
        assertThat(state(approving)).containsEntry("status", "APPROVING");
        assertThat(state(reserved)).containsEntry("status", "COMPLETED").doesNotContainEntry("webhook_first_received_at", null);
        assertThat(jdbc.queryForObject("SELECT next_lookup_at > now() + interval '23 hours' FROM donation_orders "
                + "WHERE order_id = ?", Boolean.class, reserved.orderId())).as("정기 조회 차례는 아니다").isTrue();
        assertThat(outbox(processed)).containsEntry("status", "PENDING").containsEntry("attempt_count", 1);
        assertThat(outbox(waiting)).containsEntry("status", "PENDING").containsEntry("attempt_count", 0);
        assertThat(consumer.resultsOf(waiting.orderId())).isEmpty();
        assertThat(List.of(donations(stopped), donations(unknown), donations(approving))).containsOnly(0);
        assertThat(toss.lookedUp).as("첫 앱이 조회한 결제").containsExactly(stopped.key());
        jdbc.update("UPDATE donation_orders SET updated_at = updated_at - interval '3 minutes' WHERE order_id = ?",
                approving.orderId()); // 고착 시간 2분을 대신한다

        app = start(true);

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(state(unknown)).containsEntry("status", "COMPLETED");
            assertThat(state(approving)).containsEntry("status", "COMPLETED");
            assertThat(state(reserved)).containsEntry("status", "REFUNDED");
            assertThat(jdbc.queryForList("SELECT status FROM donation_outbox", String.class)).hasSize(5).containsOnly("SENT");
        });
        for (Order order : List.of(unknown, approving, reserved, processed, waiting)) {
            assertThat(donations(order)).isEqualTo(1);
        }
        for (Order order : List.of(unknown, approving, reserved, waiting)) {
            assertThat(consumer.resultsOf(order.orderId())).containsExactly(DonationDeliveryResult.CREATED);
        }
        assertThat(consumer.resultsOf(processed.orderId())).as("이미 처리한 이벤트가 다시 왔다")
                .containsExactly(DonationDeliveryResult.CREATED, DonationDeliveryResult.ALREADY_EXISTS);
        assertThat(state(stopped)).containsEntry("status", "UNKNOWN").containsEntry("next_lookup_at", null);
        assertThat(donations(stopped)).isZero();
        assertThat(toss.lookedUp).as("멈춘 주문은 다시 조회하지 않는다")
                .containsExactlyInAnyOrder(stopped.key(), unknown.key(), approving.key(), reserved.key());
        assertThat(toss.approved).as("승인은 다시 요청하지 않는다").doesNotHaveDuplicates().hasSize(6);
    }
}
