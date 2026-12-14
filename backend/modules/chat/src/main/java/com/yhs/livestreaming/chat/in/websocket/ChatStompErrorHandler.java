package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * 클라이언트에게 가는 ERROR 프레임을 code만 담은 형태로 만든다(CH-D016 (3), stomp-protocol 4장). {@code message} 헤더에 code만
 * 담고 본문은 비운다. Spring 기본 처리기는 예외 메시지를 헤더에 넣으므로 쓰지 않는다. 예상하지 못한 예외도
 * {@code COMMON_INTERNAL_ERROR}로 바꾸고 예외 메시지·Stack Trace·인증 정보는 담지 않는다. 브로커·서버가 만든 ERROR도 같은 형태로
 * 다시 만든다. ERROR 프레임을 보낸 뒤 서버가 연결을 끊는 것은 {@code StompSubProtocolHandler}가 한다.
 */
class ChatStompErrorHandler extends StompSubProtocolErrorHandler {

    private static final Set<String> KNOWN_CODES = Arrays.stream(CommonErrorCode.values())
            .map(CommonErrorCode::code)
            .collect(Collectors.toUnmodifiableSet());

    @Override
    public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> clientMessage, Throwable ex) {
        return codeOnlyError(errorCodeFor(clientMessage, ex));
    }

    /** 브로커·서버가 만든 ERROR: 알려진 공통 code면 그 code만 남기고, 아니면 내부 오류로 바꾼다. 본문·다른 헤더는 버린다. */
    @Override
    public Message<byte[]> handleErrorMessageToClient(Message<byte[]> errorMessage) {
        String message = StompHeaderAccessor.wrap(errorMessage).getMessage();
        return codeOnlyError(KNOWN_CODES.contains(message) ? message : CommonErrorCode.INTERNAL_ERROR.code());
    }

    private static Message<byte[]> codeOnlyError(String code) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
        accessor.setMessage(code);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    static String errorCodeFor(Message<byte[]> clientMessage, Throwable ex) {
        String code = codeFromCause(ex);
        if (CommonErrorCode.INTERNAL_ERROR.code().equals(code) && beforeConnect(clientMessage)) {
            // Spring StompSubProtocolHandler는 CONNECT 전 프레임을 인바운드 채널에 넘기기 전에 IllegalStateException으로 막는다.
            // 내부 오류가 아니라 허용 밖 프레임이므로 CH-D017 (4)대로 AUTH_ACCESS_DENIED로 알린다. 예외 메시지는 보지 않는다
            return CommonErrorCode.ACCESS_DENIED.code();
        }
        return code;
    }

    /** CONNECT가 아닌 프레임인데 세션에 CONNECT 통과 표시가 없다. */
    private static boolean beforeConnect(Message<byte[]> clientMessage) {
        if (clientMessage == null) {
            return false;
        }
        SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(clientMessage.getHeaders());
        if (type == null || type == SimpMessageType.CONNECT) {
            return false;
        }
        return !ChatMessageAuthorizationManager.connected(clientMessage.getHeaders());
    }

    static String codeFromCause(Throwable ex) {
        for (Throwable current = ex; current != null; current = current.getCause()) {
            if (current instanceof ChatStompRejectedException rejected) {
                return rejected.code();
            }
            if (current instanceof LoginSessionStoreUnavailableException) {
                return CommonErrorCode.SESSION_STORE_UNAVAILABLE.code();
            }
            if (current instanceof CsrfException) {
                return CommonErrorCode.CSRF_INVALID.code();
            }
            if (current instanceof AccessDeniedException) {
                return CommonErrorCode.ACCESS_DENIED.code();
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return CommonErrorCode.INTERNAL_ERROR.code();
    }
}
