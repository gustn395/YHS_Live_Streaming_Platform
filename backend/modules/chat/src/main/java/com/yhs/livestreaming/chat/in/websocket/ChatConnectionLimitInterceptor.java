package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.in.websocket.ChatConnectionLimiter.Slot;
import com.yhs.livestreaming.member.app.api.ClientIpApi;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * 핸드셰이크에서 IP별 연결 자리를 확보한다(CH-D055). 상한이면 429로 거부하고 Upgrade하지 않는다. Origin 검사
 * ({@link ChatOriginHandshakeInterceptor}) 뒤에 두어 거부된 출처의 요청이 자리를 쓰지 않게 한다.
 *
 * <p>확보한 자리는 세션 속성으로 {@link ChatConnectionSlotHandler}에 넘긴다. Spring은 핸드셰이크 처리기가 거짓을 돌려준 실패(잘못된 Upgrade
 * 요청 등)를 예외 없이 {@code afterHandshake}에 알리므로, 예외 유무가 아니라 응답 상태가 101인지로 성공을 판단한다.
 */
final class ChatConnectionLimitInterceptor implements HandshakeInterceptor {

    /** 세션 속성이자 요청 속성 이름. 값은 {@link Slot}. */
    static final String SLOT = ChatConnectionLimitInterceptor.class.getName() + ".SLOT";

    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final ChatConnectionLimiter limiter;
    private final ClientIpApi clientIp;
    private final ChatLimitWarnings warnings;

    ChatConnectionLimitInterceptor(ChatConnectionLimiter limiter, ClientIpApi clientIp, ChatLimitWarnings warnings) {
        this.limiter = limiter;
        this.clientIp = clientIp;
        this.warnings = warnings;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        HttpServletRequest servletRequest = servletRequest(request);
        Optional<Slot> slot = limiter.tryAcquire(clientIp.rateLimitSubject(servletRequest.getRemoteAddr(),
                Collections.list(servletRequest.getHeaders(FORWARDED_FOR))));
        if (slot.isEmpty()) {
            warnings.warn(ChatLimitWarnings.Reason.CONNECTION_LIMIT);
            response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return false;
        }
        servletRequest.setAttribute(SLOT, slot.get()); // afterHandshake는 세션 속성을 받지 못한다
        attributes.put(SLOT, slot.get());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                               Exception exception) {
        if (!(servletRequest(request).getAttribute(SLOT) instanceof Slot slot)) {
            return;
        }
        int status = ((ServletServerHttpResponse) response).getServletResponse().getStatus();
        if (exception == null && status == HttpStatus.SWITCHING_PROTOCOLS.value()) {
            slot.awaitEstablishment();
        } else {
            slot.release();
        }
    }

    private static HttpServletRequest servletRequest(ServerHttpRequest request) {
        return ((ServletServerHttpRequest) request).getServletRequest();
    }
}
