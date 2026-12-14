package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.app.ChatSendCommand;
import com.yhs.livestreaming.chat.app.ChatSendRejectedException;
import com.yhs.livestreaming.chat.app.ChatSendService;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.security.Principal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;

/**
 * 메시지 전송 STOMP 입력(stomp-protocol 3.2절). 인가(재검증 포함)는 {@link ChatMessageAuthorizationManager}가 먼저 끝냈다. 작성자는
 * 핸드셰이크에서 서버가 검증한 {@link AuthenticatedMember}에서만 정한다(CH-D016 (1)).
 *
 * <ul>
 *   <li>형식 오류(JSON 해석 실패, clientMessageId 없음·UUID 아님)와 본문 규칙 위반: 개인 오류 {@code COMMON_INVALID_INPUT}. clientMessageId를
 *       안전하게 얻지 못했으면 null이다(CH-D023 (1)).</li>
 *   <li>업무 실패: 개인 오류(CH-D022). 연결은 유지된다.</li>
 *   <li>예상하지 못한 내부 오류: {@code COMMON_INTERNAL_ERROR} ERROR 프레임과 연결 종료(stomp-protocol 4장). 커밋 뒤 전파 실패는
 *       유스케이스가 처리하므로 여기 오지 않는다(CH-D024).</li>
 * </ul>
 */
@Controller
class ChatSendController {

    private static final Logger log = LoggerFactory.getLogger(ChatSendController.class);

    private final ChatSendService sends;
    private final ChatPersonalErrorSender errors;
    private final MessageChannel clientOutbound;

    ChatSendController(ChatSendService sends, ChatPersonalErrorSender errors,
                       @Qualifier("clientOutboundChannel") MessageChannel clientOutbound) {
        this.sends = sends;
        this.errors = errors;
        this.clientOutbound = clientOutbound;
    }

    @MessageMapping("/chat/{broadcastId}/send")
    void send(@DestinationVariable long broadcastId, @Payload(required = false) ChatSendRequest request,
              Principal principal, @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) String sessionId) {
        AuthenticatedMember member = member(principal);
        if (request == null || request.clientMessageId() == null) {
            unreadable(sessionId);
            return;
        }
        try {
            sends.send(new ChatSendCommand(broadcastId, member.memberId(), request.clientMessageId(),
                    request.content()));
        } catch (ChatSendRejectedException rejected) {
            errors.send(sessionId, rejected.code(), request.clientMessageId());
        }
    }

    /** 요청 본문을 읽지 못했다. 본문을 다시 해석해 clientMessageId를 찾지 않는다(CH-D023 (1)). */
    @MessageExceptionHandler(MessageConversionException.class)
    void unreadable(@Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) String sessionId) {
        errors.send(sessionId, CommonErrorCode.INVALID_INPUT, null);
    }

    /** 그 밖의 오류는 code만 담은 ERROR 프레임으로 알리고, 이 프레임을 보낸 뒤 {@code StompSubProtocolHandler}가 연결을 끊는다. */
    @MessageExceptionHandler
    void unexpected(Exception failure, @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) String sessionId) {
        String code = ChatStompErrorHandler.codeFromCause(failure);
        if (CommonErrorCode.INTERNAL_ERROR.code().equals(code)) {
            // 예외 메시지에 요청 본문이나 SQL 값이 섞일 수 있어 종류만 남긴다
            log.error("chat send failed: exception={}", failure.getClass().getName());
        }
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage(code);
        error.setSessionId(sessionId);
        error.setLeaveMutable(true);
        clientOutbound.send(MessageBuilder.createMessage(new byte[0], error.getMessageHeaders()));
    }

    private static AuthenticatedMember member(Principal principal) {
        if (principal instanceof Authentication authentication
                && authentication.getPrincipal() instanceof AuthenticatedMember member) {
            return member;
        }
        throw new ChatStompRejectedException(CommonErrorCode.UNAUTHENTICATED);
    }
}
