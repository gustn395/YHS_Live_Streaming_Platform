package com.yhs.livestreaming.chat.in.websocket;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * 핸드셰이크 Origin 검사(CH-D015 (3)). Spring 기본 Origin 검사는 Origin이 없거나 같은 출처면 통과시키므로 기대지 않는다. Origin
 * 헤더가 정확히 하나이고 그 값이 (설정 때 브라우저 Origin 형식으로 정규화한) 허용 목록에 글자 그대로 있을 때만 통과한다. 같은 출처라도
 * 목록에 없으면, Origin 없음·{@code null}·형식 오류·여러 값·대소문자나 기본 port만 다른 값이면 403으로 거부한다.
 */
class ChatOriginHandshakeInterceptor implements HandshakeInterceptor {

    private final Set<String> allowedOrigins;

    ChatOriginHandshakeInterceptor(ChatWebSocketProperties properties) {
        this.allowedOrigins = Set.copyOf(properties.allowedOrigins());
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        List<String> origins = request.getHeaders().get(HttpHeaders.ORIGIN);
        // 설정값만 정규화하고 들어온 값은 글자 그대로 비교한다(정확히 일치, CH-D015 (3)). 브라우저는 정규화된 Origin을 보낸다
        boolean allowed = origins != null && origins.size() == 1 && allowedOrigins.contains(origins.get(0));
        if (!allowed) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
        }
        return allowed;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                               Exception exception) {
    }
}
