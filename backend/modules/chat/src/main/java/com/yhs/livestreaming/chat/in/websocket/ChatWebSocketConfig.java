package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.chat.app.ChatSubscriptionService;
import com.yhs.livestreaming.global.auth.LoginSessionVerifier;
import com.yhs.livestreaming.member.app.api.ClientIpApi;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.socket.EnableWebSocketSecurity;
import org.springframework.security.messaging.web.csrf.CsrfChannelInterceptor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * 실시간 채팅 WebSocket/STOMP 구성(CH-D015~CH-D017, stomp-protocol 1·2장). 연결 경로는 {@code /ws/chat} 하나이고 SockJS는 쓰지 않는다.
 * Simple Broker가 {@code /topic}·{@code /queue}를, 애플리케이션이 {@code /app}을 맡는다. 개인 오류는 {@code /user/queue/errors}다.
 *
 * <p>보안은 Spring Security 메시징({@link EnableWebSocketSecurity})을 쓴다. 인바운드 채널 순서는 SecurityContext → CSRF → 인가다.
 * CSRF는 기본 XOR 비교 대신 원값 비교({@link CsrfChannelInterceptor})로 바꾼다. FE는 {@code XSRF-TOKEN} 쿠키 원값을 CONNECT
 * {@code X-XSRF-TOKEN} 헤더로 보내고, 서버는 핸드셰이크 때 받은 토큰과 비교한다. 순서와 SecurityContext 처리는 그대로다. 기존 HTTP CSRF
 * 구성(G-D014)은 바꾸지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
@EnableWebSocketSecurity
@EnableConfigurationProperties(ChatWebSocketProperties.class)
class ChatWebSocketConfig implements WebSocketMessageBrokerConfigurer {

    static final String ENDPOINT = "/ws/chat";

    /** 101 응답 뒤 연결 성립을 기다리는 시간(CH-BE-13 ④ 설계 세부). 보통 바로 성립하므로 넘으면 성립하지 않은 것으로 본다. */
    private static final Duration ESTABLISH_TIMEOUT = Duration.ofSeconds(10);

    private final ChatWebSocketProperties properties;
    private final ChatPresenceService presence;
    private final TaskScheduler brokerScheduler;
    private final ClientIpApi clientIp;
    private final ChatLimitWarnings warnings;
    private final ChatConnectionLimiter connections;

    /** {@code messageBrokerTaskScheduler}는 이 설정을 모아 만드는 프레임워크 구성이 등록하므로 순환을 피하려고 늦게 찾는다. */
    ChatWebSocketConfig(ChatWebSocketProperties properties, ChatPresenceService presence,
                        @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler brokerScheduler,
                        ClientIpApi clientIp, Clock clock) {
        this.properties = properties;
        this.presence = presence;
        this.brokerScheduler = brokerScheduler;
        this.clientIp = clientIp;
        this.warnings = new ChatLimitWarnings(clock);
        this.connections = new ChatConnectionLimiter(properties.maxConnectionsPerIp(), brokerScheduler,
                ESTABLISH_TIMEOUT, warnings);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Spring 기본 Origin 검사에도 같은 목록을 넣지만, 판정은 ChatOriginHandshakeInterceptor(정확히 일치, Origin 필수)가 한다
        registry.addEndpoint(ENDPOINT)
                .setAllowedOrigins(properties.allowedOrigins().toArray(String[]::new))
                .addInterceptors(new ChatOriginHandshakeInterceptor(properties),
                        new ChatConnectionLimitInterceptor(connections, clientIp, warnings));
        registry.setErrorHandler(new ChatStompErrorHandler());
    }

    /** 핸드셰이크에서 확보한 연결 자리를 연결이 끝날 때 반환한다(CH-D055). */
    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(ChatConnectionSlotHandler::new);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // /queue는 개인 오류(/user/queue/errors → 세션별 /queue/errors-user{세션}, CH-D022)만 쓴다. selector 헤더 필터는 쓰지 않는다
        SimpleBrokerRegistration simpleBroker = registry.enableSimpleBroker("/topic", "/queue");
        simpleBroker.setSelectorHeaderName(null);
        // DISCONNECT 없이 사라진 연결을 알아내려고 heartbeat를 협상한다(CH-D046 (3)). 0,0으로 연결한 클라이언트에는 적용되지 않는다
        long heartbeat = properties.heartbeatInterval().toMillis();
        simpleBroker.setHeartbeatValue(new long[] {heartbeat, heartbeat}).setTaskScheduler(brokerScheduler);
        // 조회 캐시는 브로커가 거부한 구독도 담고 해제 뒤에도 남겨, 거부된 구독에 메시지가 가고 접속자 수가 틀린다. 대신 메시지마다 전체 구독을
        // 조회한다. 조회하는 동안에는 항목이 잠깐 생기므로 오류를 모두 막지는 않는다(CH-D049)
        registry.setCacheLimit(0);
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
        // 개인 오류 큐의 SUBSCRIBE는 이 채널로 브로커에 간다. 같은 구독 ID를 Topic에 다시 쓴 연결을 잘못 세지 않으려고 알린다(CH-D044)
        registry.configureBrokerChannel().interceptors(new ChatPresenceInterceptor(presence));
    }

    /** 구독 등록 확인(CH-D041)과 접속 집계(CH-D044). 보안 인터셉터와의 순서에 기대지 않는다. 인가에서 거부된 SUBSCRIBE도 ID 이력에 적힐 수 있지만 그 연결은 끊긴다. */
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChatSubscriptionReceiptInterceptor(), new ChatPresenceInterceptor(presence));
    }

    /** Spring Security 메시징이 이 이름의 빈으로 기본 XOR CSRF 인터셉터를 바꾼다(CH-BE-03 ④ 설계 세부 Q2=a). */
    @Bean
    ChannelInterceptor csrfChannelInterceptor() {
        return new CsrfChannelInterceptor();
    }

    /** Spring Security 메시징의 인가 인터셉터가 쓰는 메시지 인가 규칙(CH-D017). */
    @Bean
    AuthorizationManager<Message<?>> chatMessageAuthorizationManager(ChatSubscriptionService subscriptions,
                                                                     LoginSessionVerifier sessions, Clock clock) {
        return new ChatMessageAuthorizationManager(subscriptions, new ChatSendAuthenticationCheck(sessions, clock),
                properties.maxSubscriptionsPerConnection(), warnings);
    }
}
