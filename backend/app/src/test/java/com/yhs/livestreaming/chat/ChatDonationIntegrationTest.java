package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertMessageDeleted;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.chat.app.ChatDonationService;
import com.yhs.livestreaming.chat.app.ChatMessagePublisher;
import com.yhs.livestreaming.donation.app.DonationSettlementService;
import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * 확정한 후원이 실제 Outbox 전달기와 Chat 구현체를 거쳐 후원 메시지가 된다(CH-T030·CH-T031·CH-T055·CH-T056, DN-T027·DN-T059, DN-D042
 * (3)). 소비자는 대역이 아니고, 실제 포트로 STOMP와 REST를 함께 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"donation.outbox.enabled=true", "donation.outbox.interval=50ms"})
@AppIntegrationTest
class ChatDonationIntegrationTest {

    private static final Duration LIMIT = Duration.ofSeconds(10);
    private static final String[] FIELDS = {"messageId", "broadcastId", "senderId", "senderNickname", "messageType",
            "content", "donationAmount", "createdAt"};

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccessTokenIssuer issuer;

    @Autowired
    private LoginSessionStore sessions;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private DonationSettlementService settlement;

    @MockitoSpyBean
    private ChatMessagePublisher publisher;

    private final HttpClient http = HttpClient.newHttpClient();
    private ChatSendFixtures f;
    private String csrf;

    @BeforeEach
    void setUp() throws Exception {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        csrf = RawStompClient.issueCsrf(port);
    }

    @AfterEach
    void cleanUp() {
        reset(publisher);
        jdbc.update("DELETE FROM donation_outbox");
        jdbc.update("DELETE FROM donations");
        jdbc.update("DELETE FROM donation_orders");
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
        redis.delete(redis.keys("chat:*"));
    }

    // ---- 도구 ----

    /** 결제 승인까지 끝난 후원을 만든다. 채팅 전달은 실제 전달기가 한다. */
    private void donate(long broadcastId, long donorId, String message) {
        UUID orderId = UUID.randomUUID();
        String key = "tgen_" + UUID.randomUUID();
        jdbc.update("INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, recipient_id, "
                + "amount, message, status, payment_key, expires_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, "
                + "5000, ?, 'APPROVING', ?, now() + interval '30 minutes', now(), now())", orderId, UUID.randomUUID(),
                broadcastId, donorId, f.ownerOf(broadcastId), message, key);
        settlement.settleApproved(orderId, new GatewayPayment(key, orderId.toString(), GatewayPaymentStatus.DONE,
                5_000, "KRW", 5_000L, Instant.now(), true));
    }

    private String outcome() throws InterruptedException {
        long deadline = System.nanoTime() + LIMIT.toNanos();
        String status;
        do {
            status = jdbc.queryForObject("SELECT status FROM donation_outbox", String.class);
            if (!"PENDING".equals(status)) {
                return status;
            }
            Thread.sleep(20); // 상태 확인 간격이다
        } while (System.nanoTime() < deadline);
        return status;
    }

    private List<Map<String, Object>> history(long broadcastId) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/broadcasts/" + broadcastId + "/chats")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonPath.read(response.body(), "$.items");
    }

    private HttpResponse<String> delete(long memberId, long broadcastId, long messageId) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/broadcasts/"
                        + broadcastId + "/chats/" + messageId))
                .header("Cookie", "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "="
                        + f.accessToken(memberId))
                .header("X-XSRF-TOKEN", csrf).DELETE().build(), HttpResponse.BodyHandlers.ofString());
    }

    private long donationMessageId() {
        return jdbc.queryForObject("SELECT id FROM chat_messages WHERE message_type = 'DONATION'", Long.class);
    }

    private static Map<String, Object> data(Frame frame) {
        return JsonPath.read(frame.body(), "$.data");
    }

    // ---- 전달과 응답 계약 ----

    @Test
    void theRealConsumerIsChat() {
        assertThat(context.getBean(DonationCompletedConsumer.class)).isInstanceOf(ChatDonationService.class);
    }

    @Test
    void aSettledDonationIsBroadcastAndListedWithTheSameFieldsAsText() throws Exception {
        long broadcast = f.liveBroadcast();
        long donor = f.member("donor01");
        RawStompClient client = f.memberReady(f.accessToken(donor), broadcast);

        donate(broadcast, donor, "응원합니다");
        Map<String, Object> donation = data(assertChatMessage(client, broadcast, "응원합니다"));
        client.sendTo("/app/chat/" + broadcast + "/send",
                "{\"clientMessageId\":\"" + UUID.randomUUID() + "\",\"content\":\"일반\"}");
        Map<String, Object> text = data(assertChatMessage(client, broadcast, "일반"));

        assertThat(outcome()).isEqualTo("SENT");
        assertThat(donation).containsOnlyKeys(FIELDS).containsEntry("messageType", "DONATION")
                .containsEntry("donationAmount", 5000).containsEntry("senderNickname", "donor01")
                .containsEntry("senderId", null);
        assertThat(text).containsOnlyKeys(FIELDS).containsEntry("messageType", "TEXT")
                .containsEntry("donationAmount", null).containsEntry("senderId", (int) donor);
        assertThat(history(broadcast)).containsExactly(text, donation);
    }

    @Test
    void aDonationWithoutMessageHasNullContentInBothChannels() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast);

        donate(broadcast, f.member("donor01"), null);

        Map<String, Object> donation = data(assertChatMessage(viewer, broadcast, null));
        assertThat(donation).containsOnlyKeys(FIELDS).containsEntry("donationAmount", 5000);
        assertThat(history(broadcast)).containsExactly(donation);
    }

    @Test
    void theDonorsMemberIdIsAnExplicitNullInBothChannelsWhileTheRowKeepsIt() throws Exception { // CH-D077
        long broadcast = f.liveBroadcast();
        long donor = f.member("donor01");
        RawStompClient viewer = f.anonymousReady(broadcast);

        donate(broadcast, donor, "응원");

        Frame frame = assertChatMessage(viewer, broadcast, "응원");
        HttpResponse<String> listed = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/broadcasts/" + broadcast + "/chats")).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(frame.body()).contains("\"senderId\":null"); // 생략이 아니라 null로 직렬화된다
        assertThat(listed.body()).contains("\"senderId\":null");
        assertThat(jdbc.queryForObject("SELECT sender_id FROM chat_messages WHERE message_type = 'DONATION'",
                Long.class)).isEqualTo(donor);
    }

    // ---- 방송 상태 (CH-D073) ----

    @ParameterizedTest
    @ValueSource(strings = {"READY", "INTERRUPTED", "ENDED"})
    void broadcastsThatAreNotLiveAlsoStoreAndPublish(String state) throws Exception {
        long broadcast = f.broadcast(state, false);
        RawStompClient viewer = f.anonymousReady(broadcast);

        donate(broadcast, f.member("donor01"), "응원");

        assertChatMessage(viewer, broadcast, "응원");
        assertThat(outcome()).isEqualTo("SENT");
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
        assertThat(history(broadcast)).hasSize("READY".equals(state) ? 0 : 1); // READY 기록은 빈 목록이다(CH-D011)
    }

    @Test
    void aDeletedBroadcastEndsTheDeliveryWithoutAMessage() throws Exception {
        long broadcast = f.broadcast("ENDED", true);

        donate(broadcast, f.member("donor01"), "응원");

        assertThat(outcome()).isEqualTo("FAILED");
        assertThat(f.totalMessages()).isZero();
    }

    // ---- 전파 실패와 재전달 (CH-D074) ----

    @Test
    void aFailedBroadcastKeepsTheMessageAndRedeliveryNeitherStoresNorPublishesAgain() throws Exception {
        long broadcast = f.liveBroadcast();
        RawStompClient viewer = f.anonymousReady(broadcast);
        doThrow(new IllegalStateException("broker down")).when(publisher).publish(any());

        donate(broadcast, f.member("donor01"), "응원");
        assertThat(outcome()).isEqualTo("SENT");
        assertThat(history(broadcast)).hasSize(1);
        assertNothing(viewer);

        reset(publisher);
        redeliver();

        assertThat(outcome()).isEqualTo("SENT");
        assertThat(f.messageCount(broadcast)).isEqualTo(1);
        assertNothing(viewer);
    }

    /** SENT를 저장하지 못한 것처럼 되돌려 같은 이벤트가 다시 전달되게 한다. */
    private void redeliver() {
        jdbc.update("UPDATE donation_outbox SET status = 'PENDING', sent_at = NULL, next_attempt_at = created_at");
    }

    // ---- 삭제 권한 (CH-D076) ----

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theDonorAndTheBroadcastOwnerCanDeleteButOthersCannot(boolean byDonor) throws Exception {
        long broadcast = f.liveBroadcast();
        long donor = f.member("donor01");
        RawStompClient viewer = f.anonymousReady(broadcast);
        donate(broadcast, donor, "응원");
        assertChatMessage(viewer, broadcast, "응원");
        assertThat(outcome()).isEqualTo("SENT");
        long message = donationMessageId();

        HttpResponse<String> denied = delete(f.member("other01"), broadcast, message);
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(history(broadcast)).hasSize(1);

        assertThat(delete(byDonor ? donor : f.ownerOf(broadcast), broadcast, message).statusCode()).isEqualTo(204);
        assertMessageDeleted(viewer.next(), broadcast, message);
        assertThat(history(broadcast)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM donations WHERE amount = 5000", Long.class)).isEqualTo(1);

        redeliver();
        assertThat(outcome()).isEqualTo("SENT");
        assertThat(history(broadcast)).isEmpty(); // 지운 메시지를 되살리지 않는다
        assertNothing(viewer);
    }
}
