package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.chat.app.ChatSubscriptionService;
import com.yhs.livestreaming.global.auth.AccessTokenExpiry;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.LoginSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * CH-T006·T007·T009·T036(인가 몫, CONNECT 전 프레임 거부는 stomp-protocol 2.2절): STOMP 명령·Destination 허용 목록(CH-D017,
 * 개인 오류 큐 구독은 로그인 연결만 CH-D022 (5)). CONNECT 전 프레임, 허용 밖 Destination·명령,
 * Destination 없는 SEND·SUBSCRIBE는 거부한다. 거부는 code를 담은 예외로 끝나고 ERROR 프레임·연결 종료로 이어진다(CH-D016 (3)).
 */
class ChatMessageAuthorizationManagerTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final int MAX_SUBSCRIPTIONS = 3;

    private final ChatSubscriptionService subscriptions = mock(ChatSubscriptionService.class);
    private final ChatSendAuthenticationCheck sendCheck = new ChatSendAuthenticationCheck(
            (sessionId, memberId) -> LoginSessionStatus.ACTIVE, Clock.fixed(NOW, ZoneOffset.UTC));
    private final ChatMessageAuthorizationManager manager = new ChatMessageAuthorizationManager(subscriptions, sendCheck,
            MAX_SUBSCRIPTIONS, new ChatLimitWarnings(Clock.fixed(NOW, ZoneOffset.UTC)));

    private final Map<String, Object> session = new HashMap<>();

    private static final Authentication ANONYMOUS = new AnonymousAuthenticationToken("key", "anonymousUser",
            List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));

    private static Authentication member() {
        UsernamePasswordAuthenticationToken token = UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedMember(42L, "USER", "sid-1"), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        token.setDetails(new AccessTokenExpiry(NOW.plusSeconds(60)));
        return token;
    }

    private Message<byte[]> frame(StompCommand command, String destination) {
        return frame(command, destination, session);
    }

    private static Message<byte[]> frame(StompCommand command, String destination, Map<String, Object> attributes) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId("ws-1");
        accessor.setSessionAttributes(attributes);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private boolean granted(Authentication authentication, Message<?> message) {
        return manager.authorize(() -> authentication, message).isGranted();
    }

    private void connect() {
        assertThat(granted(ANONYMOUS, frame(StompCommand.CONNECT, null))).isTrue();
    }

    private void assertRejected(Authentication authentication, Message<?> message, String code) {
        assertThatThrownBy(() -> manager.authorize(() -> authentication, message))
                .isInstanceOfSatisfying(ChatStompRejectedException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }

    @Test
    void connectIsAllowedForAnonymousAndMemberConnections() {
        assertThat(granted(ANONYMOUS, frame(StompCommand.CONNECT, null))).isTrue();
        assertThat(granted(member(), frame(StompCommand.STOMP, null))).isTrue();
    }

    @Test
    void heartbeatAndDisconnectNeedNoDestination() {
        SimpMessageHeaderAccessor heartbeat = SimpMessageHeaderAccessor.create(SimpMessageType.HEARTBEAT);
        heartbeat.setSessionAttributes(session);
        assertThat(granted(ANONYMOUS, MessageBuilder.createMessage(new byte[0], heartbeat.getMessageHeaders()))).isTrue();
        assertThat(granted(ANONYMOUS, frame(StompCommand.DISCONNECT, null))).isTrue();
    }

    @Test
    void framesBeforeConnectAreRejected() { // 정상 CONNECT(= CSRF 검증 통과)를 거치지 않은 SEND·SUBSCRIBE
        given(subscriptions.isSubscribable(anyLong())).willReturn(true);

        assertRejected(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"), "AUTH_ACCESS_DENIED");
        assertRejected(member(), frame(StompCommand.SEND, "/app/chat/7/send"), "AUTH_ACCESS_DENIED");
        assertRejected(ANONYMOUS, frame(StompCommand.UNSUBSCRIBE, null), "AUTH_ACCESS_DENIED");
    }

    @Test
    void subscribeToExistingBroadcastTopicIsAllowedWithoutLogin() {
        given(subscriptions.isSubscribable(7L)).willReturn(true);
        connect();

        assertThat(granted(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"))).isTrue();
    }

    @Test
    void subscribeToMissingOrDeletedBroadcastIsRejected() {
        given(subscriptions.isSubscribable(8L)).willReturn(false);
        connect();

        assertRejected(member(), frame(StompCommand.SUBSCRIBE, "/topic/chat/8"), "AUTH_ACCESS_DENIED");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "/topic/chat/0", "/topic/chat/-1", "/topic/chat/abc", "/topic/chat/07",
            "/topic/chat/7/x", "/topic/chat/7/", "/topic/chat/99999999999999999999", "/topic/chat/",
            "/topic/other/7", "/user/42/queue/errors", "/user/queue/errors/x", "/user/queue/other", "/user/queue/",
            "/user/queue/errors-x", "/queue/errors", "/queue/errors-userws-1", "/app/chat/7/send", "/queue/chat/7"})
    void subscribeOutsideAllowListIsRejectedWithoutLookup(String destination) {
        connect();

        assertRejected(member(), frame(StompCommand.SUBSCRIBE, destination), "AUTH_ACCESS_DENIED");
        verify(subscriptions, never()).isSubscribable(anyLong());
    }

    @Test
    void memberConnectionMaySubscribeToPersonalErrorQueue() { // CH-D022 (5)
        connect();

        assertThat(granted(member(), frame(StompCommand.SUBSCRIBE, "/user/queue/errors"))).isTrue();
        verify(subscriptions, never()).isSubscribable(anyLong());
    }

    @Test
    void anonymousConnectionMayNotSubscribeToPersonalErrorQueue() { // CH-D022 (5)
        connect();

        assertRejected(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/user/queue/errors"), "AUTH_ACCESS_DENIED");
    }

    @Test
    void sendFromMemberConnectionPassesRevalidation() {
        connect();

        assertThat(granted(member(), frame(StompCommand.SEND, "/app/chat/7/send"))).isTrue();
    }

    @Test
    void sendFromAnonymousConnectionIsUnauthenticated() {
        connect();

        assertRejected(ANONYMOUS, frame(StompCommand.SEND, "/app/chat/7/send"), "AUTH_UNAUTHENTICATED");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "/app/chat/0/send", "/app/chat/7", "/app/chat/7/send/x", "/app/chat/abc/send",
            "/topic/chat/7", "/user/queue/errors", "/app/other"})
    void sendOutsideAllowListIsRejected(String destination) {
        connect();

        assertRejected(member(), frame(StompCommand.SEND, destination), "AUTH_ACCESS_DENIED");
    }

    @ParameterizedTest
    @EnumSource(value = StompCommand.class, names = {"ACK", "NACK", "BEGIN", "COMMIT", "ABORT"})
    void unsupportedCommandsAreRejected(StompCommand command) {
        connect();

        assertRejected(member(), frame(command, null), "AUTH_ACCESS_DENIED");
    }

    @Test
    void unsubscribeAfterConnectIsAllowed() {
        connect();

        assertThat(granted(ANONYMOUS, frame(StompCommand.UNSUBSCRIBE, null))).isTrue();
    }

    // ---- CH-T050: 연결당 누적 구독 제한(CH-D054)

    @Test
    void subscriptionsBeyondTheLimitAreRejectedWithoutLookup() {
        given(subscriptions.isSubscribable(7L)).willReturn(true);
        connect();
        for (int i = 0; i < MAX_SUBSCRIPTIONS; i++) {
            assertThat(granted(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"))).isTrue();
        }

        assertRejected(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"), "COMMON_TOO_MANY_REQUESTS");
        assertRejected(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"), "COMMON_TOO_MANY_REQUESTS");
        verify(subscriptions, times(MAX_SUBSCRIPTIONS)).isSubscribable(7L);
    }

    @Test
    void personalErrorQueueAndRejectedSubscriptionsAlsoCount() {
        given(subscriptions.isSubscribable(8L)).willReturn(false);
        connect();
        assertThat(granted(member(), frame(StompCommand.SUBSCRIBE, "/user/queue/errors"))).isTrue();
        assertRejected(member(), frame(StompCommand.SUBSCRIBE, "/topic/chat/8"), "AUTH_ACCESS_DENIED"); // 없는 방송
        assertRejected(member(), frame(StompCommand.SUBSCRIBE, null), "AUTH_ACCESS_DENIED"); // 허용 밖 경로

        assertRejected(member(), frame(StompCommand.SUBSCRIBE, "/user/queue/errors"), "COMMON_TOO_MANY_REQUESTS");
    }

    @Test
    void unsubscribingOrSendingConnectAgainDoesNotGiveTheCountBack() {
        given(subscriptions.isSubscribable(7L)).willReturn(true);
        connect();
        for (int i = 0; i < MAX_SUBSCRIPTIONS; i++) {
            assertThat(granted(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"))).isTrue();
            assertThat(granted(ANONYMOUS, frame(StompCommand.UNSUBSCRIBE, null))).isTrue();
        }
        connect();

        assertRejected(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"), "COMMON_TOO_MANY_REQUESTS");
    }

    @Test
    void missingCounterOnAConnectedSessionIsRejectedInsteadOfStartingOver() { // 셀 수 없으면 허용하지 않는다
        given(subscriptions.isSubscribable(7L)).willReturn(true);
        session.put(ChatMessageAuthorizationManager.CONNECTED_ATTRIBUTE, Boolean.TRUE);

        assertRejected(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7"), "AUTH_ACCESS_DENIED");
        verify(subscriptions, never()).isSubscribable(anyLong());
    }

    @Test
    void concurrentSubscriptionsOfOneConnectionNeverExceedTheLimit() throws Exception {
        given(subscriptions.isSubscribable(7L)).willReturn(true);
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 200; round++) {
                Map<String, Object> attributes = new ConcurrentHashMap<>();
                manager.authorize(() -> ANONYMOUS, frame(StompCommand.CONNECT, null, attributes));
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<Boolean>> results = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    results.add(pool.submit(() -> {
                        start.await();
                        try {
                            return granted(ANONYMOUS, frame(StompCommand.SUBSCRIBE, "/topic/chat/7", attributes));
                        } catch (ChatStompRejectedException rejected) {
                            assertThat(rejected.code()).isEqualTo("COMMON_TOO_MANY_REQUESTS");
                            return false;
                        }
                    }));
                }
                int allowed = 0;
                for (Future<Boolean> result : results) {
                    allowed += result.get() ? 1 : 0;
                }
                assertThat(allowed).isEqualTo(MAX_SUBSCRIPTIONS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void messageWithoutSessionAttributesIsRejected() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertRejected(ANONYMOUS, message, "AUTH_ACCESS_DENIED");
    }
}
