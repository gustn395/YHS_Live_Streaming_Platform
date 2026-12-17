package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.history;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * 여러 사용자가 두 방송에서 동시에 전송·삭제·구독해도 저장·전파·삭제 결과가 같은지(CH-T033) 실제 WebSocket·PostgreSQL로 본다. 건수가 아니라
 * 메시지 식별자와 연결의 조합마다 대조한다(누락과 중복이 서로 가려지지 않게). 순서는 고정하지 않고, 어떤 순서로 겹쳐도 성립해야 하는 결과만 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AppIntegrationTest
class ChatConcurrentUsersIntegrationTest {

    private static final int SENDERS_PER_BROADCAST = 5;
    private static final int MESSAGES_PER_SENDER = 20;
    private static final int MESSAGES_PER_BROADCAST = SENDERS_PER_BROADCAST * MESSAGES_PER_SENDER;
    private static final int LATE_VIEWERS_PER_BROADCAST = 5;
    /** 발신자마다 중간 입장이 모두 끝난 뒤에 보내는 수. 절반은 지울 메시지다. */
    private static final int SENT_AFTER_LATE_JOIN = 4;
    private static final String DELETE_MARK = "지울 메시지";
    private static final Duration WAIT = Duration.ofSeconds(20);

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

    private final ExecutorService users = Executors.newCachedThreadPool();
    private final HttpClient http = HttpClient.newHttpClient();
    private final List<RawStompClient> lateClients = new ArrayList<>();
    private ChatSendFixtures f;
    private String csrf;

    @BeforeEach
    void setUp() throws Exception {
        f = new ChatSendFixtures(port, jdbc, issuer, sessions, context);
        csrf = RawStompClient.issueCsrf(port);
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        users.shutdownNow();
        users.awaitTermination(WAIT.toSeconds(), TimeUnit.SECONDS); // 실패로 끝났을 때 남은 작업이 정리와 겹치지 않게 한다
        synchronized (lateClients) {
            lateClients.forEach(RawStompClient::abort);
        }
        f.cleanUp();
        redis.delete(redis.keys("auth:*"));
    }

    private record Sent(long senderId, String content) {
    }

    /** 한 방송에서 처음부터 끝까지 연결해 있는 사람들. */
    private final class Room {

        private final long id = f.liveBroadcast();
        private final String ownerToken = f.accessToken(f.ownerOf(id));
        private final Map<Long, String> tokens = new HashMap<>();
        private final Map<Long, RawStompClient> senders = new HashMap<>();
        private final RawStompClient moderator; // 방송자. 받은 메시지 중 일부를 작성자와 동시에 지운다
        private final Map<UUID, Sent> sent = new ConcurrentHashMap<>();
        private final Set<String> sentAfterLateJoin = ConcurrentHashMap.newKeySet();
        private final CountDownLatch lateJoined = new CountDownLatch(LATE_VIEWERS_PER_BROADCAST);

        private Room(String name) throws Exception {
            for (int i = 0; i < SENDERS_PER_BROADCAST; i++) {
                long member = f.member(name + i);
                tokens.put(member, f.accessToken(member));
                senders.put(member, f.memberReady(tokens.get(member), id));
            }
            moderator = f.memberReady(ownerToken, id);
        }
    }

    /** 연결 하나가 받은 것. 같은 알림을 두 번 받으면 목록에 두 번 남는다. {@code originals}는 messageId별 작성자와 본문이다. */
    private record Received(List<Long> messages, List<Long> deletions, Map<Long, Sent> originals) {

        private Received() {
            this(new ArrayList<>(), new ArrayList<>(), new HashMap<>());
        }
    }

    /** 중간에 들어온 화면에 마지막으로 보이는 메시지, 실시간으로 받은 것, 입장하고 조회한 기록. */
    private record Late(Set<Long> visible, Received live, Map<Long, Sent> history) {
    }

    @Test
    void concurrentSendDeleteAndSubscribeLeaveStorageLiveDeliveryAndHistoryConsistent() throws Exception {
        List<Room> rooms = List.of(new Room("concurA"), new Room("concurB"));
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> sending = new ArrayList<>();
        Map<Room, Future<Received>> moderating = new HashMap<>();
        Map<Room, List<Future<Late>>> late = new HashMap<>();
        for (Room room : rooms) {
            room.senders.forEach((member, client) -> sending.add(users.submit(() -> sendAll(room, member, client, start))));
            moderating.put(room, users.submit(() -> moderate(room)));
            for (int i = 0; i < LATE_VIEWERS_PER_BROADCAST; i++) {
                int joinAfter = (i + 1) * MESSAGES_PER_BROADCAST / (LATE_VIEWERS_PER_BROADCAST + 2);
                late.computeIfAbsent(room, key -> new ArrayList<>())
                        .add(users.submit((Callable<Late>) () -> joinLate(room, joinAfter)));
            }
        }

        start.countDown();
        for (Future<?> task : sending) {
            task.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        for (Room room : rooms) {
            Received byModerator = moderating.get(room).get(2 * WAIT.toSeconds(), TimeUnit.SECONDS);
            Map<Long, UUID> stored = assertStoredExactlyOnce(room);
            Set<Long> deleted = deletedIds(room);
            assertThat(deleted).hasSize(MESSAGES_PER_BROADCAST / 2);

            Map<Long, Sent> originals = new HashMap<>();
            stored.forEach((messageId, id) -> originals.put(messageId, room.sent.get(id)));
            assertReceivedExactlyOnce(byModerator, originals, deleted);
            for (RawStompClient sender : room.senders.values()) {
                assertReceivedExactlyOnce(drain(sender, room, deleted.size()), originals, deleted);
                assertNothing(sender); // 더 온 것도, 개인 오류도 없다
            }
            assertNothing(room.moderator);

            Set<Long> visible = new HashSet<>(stored.keySet());
            visible.removeAll(deleted);
            Map<Long, Sent> history = allHistory(room.id);
            assertThat(history.keySet()).containsExactlyElementsOf(visible.stream().sorted().toList());
            assertThat(originals).containsAllEntriesOf(history);
            Set<Long> afterJoin = new HashSet<>(stored.keySet());
            afterJoin.removeIf(id -> !room.sentAfterLateJoin.contains(originals.get(id).content));
            Set<Long> deletedAfterJoin = new HashSet<>(afterJoin);
            deletedAfterJoin.retainAll(deleted);
            assertThat(deletedAfterJoin).hasSize(SENDERS_PER_BROADCAST * SENT_AFTER_LATE_JOIN / 2);
            for (Future<Late> viewer : late.get(room)) { // 중간에 들어온 화면도 같은 목록이 된다
                Late joined = viewer.get(2 * WAIT.toSeconds(), TimeUnit.SECONDS);
                assertThat(joined.visible).containsExactlyInAnyOrderElementsOf(visible);
                // 입장한 뒤의 전송과 삭제는 모두 실시간으로 받았다(기록 조회만으로 맞은 것이 아니다)
                assertThat(joined.live.messages).containsAll(afterJoin);
                assertThat(joined.live.deletions).containsAll(deletedAfterJoin).isSubsetOf(deleted);
                assertThat(originals).containsAllEntriesOf(joined.live.originals).containsAllEntriesOf(joined.history);
            }
        }
    }

    // ---- 사용자 ----

    private void sendAll(Room room, long member, RawStompClient client, CountDownLatch start) {
        await(start);
        for (int i = 0; i < MESSAGES_PER_SENDER; i++) {
            if (i == MESSAGES_PER_SENDER - SENT_AFTER_LATE_JOIN) {
                await(room.lateJoined); // 남은 전송과 그 삭제는 중간 입장과 반드시 겹친다
            }
            UUID id = UUID.randomUUID();
            String content = (i % 2 == 0 ? DELETE_MARK : "남길 메시지") + " " + member + "-" + i;
            room.sent.put(id, new Sent(member, content));
            if (i >= MESSAGES_PER_SENDER - SENT_AFTER_LATE_JOIN) {
                room.sentAfterLateJoin.add(content);
            }
            send(client, room.id, body(id, content));
        }
    }

    /** 받은 메시지 중 절반을 작성자와 방송자가 동시에 지운다. 알림은 한 번이어야 한다. */
    private Received moderate(Room room) throws Exception {
        List<Future<Integer>> deletions = new ArrayList<>();
        Received received = new Received();
        while (received.messages.size() < MESSAGES_PER_BROADCAST
                || received.deletions.size() < MESSAGES_PER_BROADCAST / 2) {
            Frame frame = room.moderator.poll(WAIT);
            assertThat(frame).as("방송 %d에서 받은 것: %s", room.id, received).isNotNull();
            if (record(frame, room.id, received)
                    && ((String) JsonPath.read(frame.body(), "$.data.content")).startsWith(DELETE_MARK)) {
                long messageId = received.messages.get(received.messages.size() - 1);
                long sender = ((Number) JsonPath.read(frame.body(), "$.data.senderId")).longValue();
                deletions.add(users.submit(() -> delete(room.tokens.get(sender), room.id, messageId)));
                deletions.add(users.submit(() -> delete(room.ownerToken, room.id, messageId)));
            }
        }
        for (Future<Integer> deletion : deletions) {
            assertThat(deletion.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(204);
        }
        return received;
    }

    /** 전송이 이어지는 중에 들어와 RECEIPT → 기록 조회 → 실시간 수신을 합친다(화면과 같은 순서). 마지막에 보이는 메시지 ID와 실시간으로 받은 것을 돌려준다. */
    private Late joinLate(Room room, int joinAfter) throws Exception {
        for (long limit = System.nanoTime() + WAIT.toNanos(); f.messageCount(room.id) < joinAfter; Thread.sleep(5)) {
            assertThat(System.nanoTime()).isLessThan(limit);
        }
        RawStompClient client = RawStompClient.open(port, ChatSendFixtures.ORIGIN, "XSRF-TOKEN=" + csrf);
        synchronized (lateClients) {
            lateClients.add(client);
        }
        client.connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        client.subscribeWithReceipt("late", "/topic/chat/" + room.id, "late");
        // RECEIPT는 브로커가 구독을 등록한 뒤에 보내므로(CH-D041) 그 사이에 전파된 메시지는 RECEIPT보다 먼저 온다. 이것도 실시간 수신이다
        Received live = new Received();
        Frame next = client.next();
        for (; !next.command().equals("RECEIPT"); next = client.next()) {
            record(next, room.id, live);
        }
        assertThat(next.header("receipt-id")).isEqualTo("late");
        room.lateJoined.countDown();
        Map<Long, Sent> history = allHistory(room.id);
        Set<Long> visible = new HashSet<>(history.keySet());

        for (long limit = System.nanoTime() + WAIT.toNanos(); !receivedEverythingExpected(room, live, history); ) {
            Frame frame = client.poll(Duration.ofNanos(Math.max(0, limit - System.nanoTime())));
            assertThat(frame).as("입장한 뒤에 받은 것: %s", live).isNotNull();
            record(frame, room.id, live);
        }
        // 와야 할 것은 모두 받았다. 더 오는 것(잘못 온 중복·다른 알림)이 있는지만 본다
        for (Frame frame = client.poll(Duration.ofSeconds(5)); frame != null; frame = client.poll(Duration.ofSeconds(5))) {
            record(frame, room.id, live);
        }
        assertThat(live.messages).doesNotHaveDuplicates();
        assertThat(live.deletions).doesNotHaveDuplicates();
        visible.addAll(live.messages);
        live.deletions.forEach(visible::remove);
        return new Late(visible, live, history);
    }

    /** 입장한 뒤에 보낸 메시지를 모두 받았고, 기록이나 실시간으로 본 지울 메시지의 삭제 알림도 모두 받았는지. */
    private static boolean receivedEverythingExpected(Room room, Received live, Map<Long, Sent> history) {
        Map<Long, Sent> seen = new HashMap<>(history);
        seen.putAll(live.originals);
        return live.originals.values().stream().filter(sent -> room.sentAfterLateJoin.contains(sent.content)).count()
                == SENDERS_PER_BROADCAST * SENT_AFTER_LATE_JOIN
                && seen.entrySet().stream().filter(message -> message.getValue().content.startsWith(DELETE_MARK))
                .allMatch(message -> live.deletions.contains(message.getKey()));
    }

    // ---- 수신·대조 ----

    private static Received drain(RawStompClient client, Room room, int deletions) {
        Received received = new Received();
        for (int i = 0; i < MESSAGES_PER_BROADCAST + deletions; i++) {
            Frame frame = client.poll(WAIT);
            assertThat(frame).as("받은 것: %s", received).isNotNull();
            record(frame, room.id, received);
        }
        return received;
    }

    /** 그 방송의 Topic 프레임만 허용한다. 새 메시지면 true, 삭제 알림이면 false다. */
    private static boolean record(Frame frame, long broadcastId, Received received) {
        assertThat(frame.command()).isEqualTo("MESSAGE");
        assertThat(frame.header("destination")).isEqualTo("/topic/chat/" + broadcastId);
        assertThat(((Number) JsonPath.read(frame.body(), "$.data.broadcastId")).longValue()).isEqualTo(broadcastId);
        long messageId = ((Number) JsonPath.read(frame.body(), "$.data.messageId")).longValue();
        String type = JsonPath.read(frame.body(), "$.type");
        assertThat(type).isIn(ChatSendFixtures.CHAT_MESSAGE, "MESSAGE_DELETED");
        boolean message = type.equals(ChatSendFixtures.CHAT_MESSAGE);
        (message ? received.messages : received.deletions).add(messageId);
        if (message) {
            received.originals.put(messageId, original(JsonPath.read(frame.body(), "$.data")));
        }
        return message;
    }

    private static Sent original(Map<String, Object> message) {
        return new Sent(((Number) message.get("senderId")).longValue(), (String) message.get("content"));
    }

    private static void assertReceivedExactlyOnce(Received received, Map<Long, Sent> stored, Set<Long> deleted) {
        assertThat(received.messages).containsExactlyInAnyOrderElementsOf(stored.keySet());
        assertThat(received.originals).isEqualTo(stored);
        assertThat(received.deletions).containsExactlyInAnyOrderElementsOf(deleted);
    }

    /** 보낸 식별자마다 그 방송에 한 건이고 작성자·본문이 같다. messageId → 식별자. */
    private Map<Long, UUID> assertStoredExactlyOnce(Room room) {
        Map<Long, UUID> stored = new HashMap<>();
        jdbc.query("SELECT id, client_message_id, sender_id, content FROM chat_messages WHERE broadcast_id = ?", row -> {
            UUID id = row.getObject("client_message_id", UUID.class);
            assertThat(new Sent(row.getLong("sender_id"), row.getString("content"))).isEqualTo(room.sent.get(id));
            stored.put(row.getLong("id"), id);
        }, room.id);
        assertThat(stored.values()).containsExactlyInAnyOrderElementsOf(room.sent.keySet());
        return stored;
    }

    /** 논리 삭제된 메시지. 지우기로 한 메시지와 정확히 같아야 한다. */
    private Set<Long> deletedIds(Room room) {
        Set<Long> deleted = new HashSet<>();
        jdbc.query("SELECT id, content, deleted_at IS NOT NULL AS deleted FROM chat_messages WHERE broadcast_id = ?",
                row -> {
                    assertThat(row.getBoolean("deleted")).isEqualTo(row.getString("content").startsWith(DELETE_MARK));
                    if (row.getBoolean("deleted")) {
                        deleted.add(row.getLong("id"));
                    }
                }, room.id);
        return deleted;
    }

    /** {@code after} 방향으로 끝까지 읽은 기록(받은 순서). messageId → 작성자와 본문. */
    private Map<Long, Sent> allHistory(long broadcastId) throws Exception {
        Map<Long, Sent> items = new LinkedHashMap<>();
        Number cursor = 0;
        while (cursor != null) {
            String page = history(port, broadcastId, "?size=30&after=" + cursor, null);
            List<Map<String, Object>> read = JsonPath.read(page, "$.items");
            for (Map<String, Object> item : read) {
                assertThat(items.put(((Number) item.get("messageId")).longValue(), original(item))).isNull();
            }
            Number next = JsonPath.read(page, "$.nextCursor");
            if (next != null) {
                assertThat(next.longValue()).as("다음 커서").isGreaterThan(cursor.longValue());
            }
            cursor = next;
        }
        return items;
    }

    private int delete(String token, long broadcastId, long messageId) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/broadcasts/"
                        + broadcastId + "/chats/" + messageId))
                .header("Cookie", "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + token)
                .header("X-XSRF-TOKEN", csrf).DELETE().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(WAIT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
