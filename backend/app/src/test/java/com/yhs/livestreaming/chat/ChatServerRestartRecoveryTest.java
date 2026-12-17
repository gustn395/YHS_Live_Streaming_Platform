package com.yhs.livestreaming.chat;

import static com.yhs.livestreaming.chat.ChatSendFixtures.assertChatMessage;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertNothing;
import static com.yhs.livestreaming.chat.ChatSendFixtures.assertReceipt;
import static com.yhs.livestreaming.chat.ChatSendFixtures.body;
import static com.yhs.livestreaming.chat.ChatSendFixtures.history;
import static com.yhs.livestreaming.chat.ChatSendFixtures.messageIds;
import static com.yhs.livestreaming.chat.ChatSendFixtures.send;
import static org.assertj.core.api.Assertions.assertThat;

import chatload.LoadEnvironment;
import chatload.ServerProcess;
import com.jayway.jsonpath.JsonPath;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import testsupport.RawStompClient;
import testsupport.RawStompClient.Frame;

/**
 * 서버 재시작 뒤의 복구(CH-T038, CH-D040~CH-D043). 실제 서버 프로세스를 종료 처리 없이 강제로 끝내고 새 프로세스로 띄운다. 메모리의 구독·브로커
 * 상태는 사라지고 PostgreSQL·Redis만 남는다.
 */
class ChatServerRestartRecoveryTest {

    private final LoadEnvironment environment = new LoadEnvironment();
    private final List<RawStompClient> clients = new ArrayList<>();
    private ServerProcess server;

    @AfterEach
    void stop() {
        try (environment) { // 서버 종료가 실패해도 컨테이너를 정리한다. 둘 다 실패하면 먼저 난 예외에 덧붙는다
            clients.forEach(RawStompClient::abort);
            if (server != null) {
                server.kill();
            }
        }
    }

    @Test
    void messagesSavedBeforeAKilledServerAreRecoveredWithoutLossOrDuplicateAfterRestart() throws Exception {
        server = start("before");
        long sender = environment.member("restartSender");
        long viewer = environment.member("restartViewer");
        long broadcast = environment.liveBroadcast(sender);
        String senderToken = server.token(sender);
        String viewerToken = server.token(viewer);

        RawStompClient senderClient = ready(senderToken, broadcast);
        RawStompClient viewerClient = ready(viewerToken, broadcast);
        long first = sent(senderClient, viewerClient, broadcast, UUID.randomUUID(), "첫 번째");
        long deleted = sent(senderClient, viewerClient, broadcast, UUID.randomUUID(), "지울 메시지");
        deleteMessage(senderToken, broadcast, deleted);
        assertThat((String) JsonPath.read(viewerClient.next().body(), "$.type")).isEqualTo("MESSAGE_DELETED");
        assertThat((String) JsonPath.read(senderClient.next().body(), "$.type")).isEqualTo("MESSAGE_DELETED");
        viewerClient.abort(); // 보는 사람은 여기까지만 받았다

        pauseForRateLimit();
        long missed = received(sendOnly(senderClient, broadcast, UUID.randomUUID(), "놓친 메시지"));
        UUID uncertain = UUID.randomUUID();
        long last = received(sendOnly(senderClient, broadcast, uncertain, "응답을 못 받았다고 볼 메시지"));

        server.kill();
        awaitLost(senderClient);
        server = start("after");

        // 재시작한 서버는 이전 로그인 세션·토큰을 그대로 받아들인다
        RawStompClient viewerAgain = ready(viewerToken, broadcast);
        RawStompClient senderAgain = ready(senderToken, broadcast);
        assertThat(messageIds(history(server.port(), broadcast, "?after=" + deleted, viewerToken)))
                .containsExactlyInAnyOrder(missed, last).doesNotHaveDuplicates();
        assertThat(messageIds(history(server.port(), broadcast, "?after=" + first, viewerToken)))
                .containsExactly(missed, last); // 삭제는 재시작 뒤에도 남아 조회에서 빠진다
        String all = history(server.port(), broadcast, "", viewerToken);
        assertThat(messageIds(all)).containsExactlyInAnyOrder(first, missed, last).doesNotHaveDuplicates();
        assertThat(all).doesNotContain("지울 메시지");

        // 같은 식별자로 다시 보내도 저장·전파가 늘지 않고, 거부된 것도 아니다(개인 오류 없음)
        pauseForRateLimit();
        send(senderAgain, broadcast, body(uncertain, "응답을 못 받았다고 볼 메시지"));
        assertNothing(viewerAgain);
        assertNothing(senderAgain);
        assertThat(messageIds(history(server.port(), broadcast, "?after=" + deleted, viewerToken))).hasSize(2);

        // 재연결한 구독은 새 메시지를 실시간으로 받는다
        pauseForRateLimit();
        long after = sent(senderAgain, viewerAgain, broadcast, UUID.randomUUID(), "재시작 뒤 메시지");
        assertThat(after).isGreaterThan(last);
    }

    private ServerProcess start(String name) {
        return ServerProcess.start(environment, 0, "512m",
                Path.of("build", "chatload", "restart-test", "server-" + name + ".log"));
    }

    /** 화면과 같은 순서로 개인 오류 큐와 Topic을 구독하고, Topic RECEIPT를 받아야 준비된 것으로 본다. */
    private RawStompClient ready(String token, long broadcast) throws Exception {
        String csrf = RawStompClient.issueCsrf(server.port());
        RawStompClient client = RawStompClient.open(server.port(), LoadEnvironment.ORIGIN,
                "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + token);
        clients.add(client);
        client.connect(csrf);
        assertThat(client.next().command()).isEqualTo("CONNECTED");
        client.subscribe("e", "/user/queue/errors");
        client.subscribeWithReceipt("t", "/topic/chat/" + broadcast, "ready");
        assertReceipt(client, "ready");
        return client;
    }

    private long sent(RawStompClient from, RawStompClient to, long broadcast, UUID id, String content) {
        long messageId = received(sendOnly(from, broadcast, id, content));
        assertThat(received(assertChatMessage(to, broadcast, content))).isEqualTo(messageId);
        return messageId;
    }

    private Frame sendOnly(RawStompClient from, long broadcast, UUID id, String content) {
        send(from, broadcast, body(id, content));
        return assertChatMessage(from, broadcast, content);
    }

    private static long received(Frame frame) {
        return ((Number) JsonPath.read(frame.body(), "$.data.messageId")).longValue();
    }

    private static void awaitLost(RawStompClient client) throws InterruptedException {
        for (int i = 0; i < 100 && !client.isClosed(); i++) {
            Thread.sleep(100);
        }
        assertThat(client.isClosed()).as("서버가 죽으면 연결이 끊긴다").isTrue();
    }

    /** 전송 제한은 운영 기본값(1초 2건)이다. */
    private static void pauseForRateLimit() throws InterruptedException {
        Thread.sleep(1_100);
    }

    private void deleteMessage(String token, long broadcast, long messageId) throws Exception {
        String csrf = RawStompClient.issueCsrf(server.port());
        HttpResponse<Void> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + server.port() + "/api/v1/broadcasts/" + broadcast + "/chats/" + messageId))
                .header("Cookie", "XSRF-TOKEN=" + csrf + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + token)
                .header("X-XSRF-TOKEN", csrf).DELETE().build(), HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isEqualTo(204);
    }
}
