package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.InvalidCsrfTokenException;
import org.springframework.security.web.csrf.MissingCsrfTokenException;
import org.springframework.security.web.csrf.DefaultCsrfToken;

/**
 * CH-T007·T009·T010·T011·T036(ERROR 프레임 몫): 거부·오류를 code만 담은 ERROR 프레임으로 바꾼다(CH-D016 (3), stomp-protocol 4장). 예상하지
 * 못한 내부 예외도 {@code COMMON_INTERNAL_ERROR}로 처리하고, 예외 메시지·Stack Trace·인증 정보는 프레임에 넣지 않는다.
 */
class ChatStompErrorHandlerTest {

    private static final String SECRET = "redis://user:pw@10.0.0.1 token=eyJhbGciOi";

    private final ChatStompErrorHandler handler = new ChatStompErrorHandler();

    static Stream<Arguments> errors() {
        DefaultCsrfToken token = new DefaultCsrfToken("X-XSRF-TOKEN", "_csrf", "secret-token");
        return Stream.of(
                Arguments.of(new ChatStompRejectedException(CommonErrorCode.UNAUTHENTICATED), "AUTH_UNAUTHENTICATED"),
                Arguments.of(new ChatStompRejectedException(CommonErrorCode.ACCESS_DENIED), "AUTH_ACCESS_DENIED"),
                Arguments.of(new LoginSessionStoreUnavailableException(SECRET, new RuntimeException(SECRET)),
                        "AUTH_SESSION_STORE_UNAVAILABLE"),
                Arguments.of(new InvalidCsrfTokenException(token, "forged"), "AUTH_CSRF_INVALID"),
                Arguments.of(new MissingCsrfTokenException(null), "AUTH_CSRF_INVALID"),
                Arguments.of(new AccessDeniedException(SECRET), "AUTH_ACCESS_DENIED"),
                Arguments.of(new IllegalStateException(SECRET), "COMMON_INTERNAL_ERROR"),
                Arguments.of(new NullPointerException(), "COMMON_INTERNAL_ERROR"));
    }

    @ParameterizedTest
    @MethodSource("errors")
    void wrappedClientErrorBecomesCodeOnlyErrorFrame(Throwable cause, String code) {
        Message<byte[]> client = clientFrame();
        Throwable wrapped = new MessageDeliveryException(client, "Failed to send message: " + SECRET, cause);

        Message<byte[]> error = handler.handleClientMessageProcessingError(client, wrapped);

        assertCodeOnly(error, code);
    }

    @ParameterizedTest
    @MethodSource("errors")
    void unwrappedErrorBecomesCodeOnlyErrorFrame(Throwable cause, String code) {
        assertCodeOnly(handler.handleClientMessageProcessingError(null, cause), code);
    }

    @Test
    void frameBeforeConnectRejectedByStompHandlerIsAccessDenied() {
        // Spring StompSubProtocolHandler는 CONNECT 전 프레임을 채널에 넘기기 전에 IllegalStateException으로 막는다(세션 속성 없음)
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/topic/chat/7");
        Message<byte[]> client = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertCodeOnly(handler.handleClientMessageProcessingError(client, new IllegalStateException(SECRET)),
                "AUTH_ACCESS_DENIED");
    }

    @Test
    void unexpectedErrorAfterConnectStaysInternalError() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination("/app/chat/7/send");
        accessor.setSessionAttributes(new HashMap<>(Map.of(ChatMessageAuthorizationManager.CONNECTED_ATTRIBUTE, true)));
        Message<byte[]> client = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertCodeOnly(handler.handleClientMessageProcessingError(client, new IllegalStateException(SECRET)),
                "COMMON_INTERNAL_ERROR");
    }

    @Test
    void unexpectedErrorOnConnectStaysInternalError() {
        Message<byte[]> client = MessageBuilder.createMessage(new byte[0],
                StompHeaderAccessor.create(StompCommand.CONNECT).getMessageHeaders());

        assertCodeOnly(handler.handleClientMessageProcessingError(client, new IllegalStateException(SECRET)),
                "COMMON_INTERNAL_ERROR");
    }

    @Test
    void serverSideErrorWithUnknownContentBecomesCodeOnlyInternalError() { // 브로커·서버가 만든 ERROR도 code만 내보낸다
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
        accessor.setMessage(SECRET);
        accessor.setNativeHeader("detail", SECRET);
        Message<byte[]> error = MessageBuilder.createMessage(SECRET.getBytes(), accessor.getMessageHeaders());

        assertCodeOnly(handler.handleErrorMessageToClient(error), "COMMON_INTERNAL_ERROR");
    }

    @Test
    void serverSideErrorWithKnownCodeKeepsOnlyThatCode() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
        accessor.setMessage("AUTH_ACCESS_DENIED");
        accessor.setNativeHeader("detail", SECRET);
        Message<byte[]> error = MessageBuilder.createMessage(SECRET.getBytes(), accessor.getMessageHeaders());

        assertCodeOnly(handler.handleErrorMessageToClient(error), "AUTH_ACCESS_DENIED");
    }

    private static Message<byte[]> clientFrame() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination("/app/chat/7/send");
        accessor.setReceipt("r-1");
        accessor.setSessionAttributes(new HashMap<>(Map.of(ChatMessageAuthorizationManager.CONNECTED_ATTRIBUTE, true)));
        return MessageBuilder.createMessage(SECRET.getBytes(), accessor.getMessageHeaders());
    }

    private static void assertCodeOnly(Message<byte[]> error, String code) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(error);
        assertThat(accessor.getCommand()).isEqualTo(StompCommand.ERROR);
        assertThat(accessor.getMessage()).isEqualTo(code);
        assertThat(error.getPayload()).isEmpty();
        assertThat(accessor.toNativeHeaderMap().toString()).doesNotContain("redis", "eyJ", "secret-token", "Exception");
    }
}
