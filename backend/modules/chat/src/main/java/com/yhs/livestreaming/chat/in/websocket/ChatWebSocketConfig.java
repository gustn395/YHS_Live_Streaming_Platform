package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.app.ChatOutboundProperties;
import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.chat.app.ChatSubscriptionService;
import com.yhs.livestreaming.global.auth.LoginSessionVerifier;
import com.yhs.livestreaming.member.app.api.ClientIpApi;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.SubscribableChannel;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.socket.EnableWebSocketSecurity;
import org.springframework.security.messaging.web.csrf.CsrfChannelInterceptor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.messaging.SubProtocolWebSocketHandler;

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
@EnableConfigurationProperties({ChatWebSocketProperties.class, ChatOutboundProperties.class})
class ChatWebSocketConfig implements WebSocketMessageBrokerConfigurer {

    static final String ENDPOINT = "/ws/chat";

    /** 101 응답 뒤 연결 성립을 기다리는 시간(CH-BE-13 ④ 설계 세부). 보통 바로 성립하므로 넘으면 성립하지 않은 것으로 본다. */
    private static final Duration ESTABLISH_TIMEOUT = Duration.ofSeconds(10);

    /** 한 연결에 메시지를 보내기 시작해 이 시간이 지나면 느린 연결로 본다(CH-D062). */
    private static final int SEND_TIME_LIMIT_MS = 10_000;

    private final ChatWebSocketProperties properties;
    private final ChatOutboundProperties outbound;
    private final ChatPresenceService presence;
    private final TaskScheduler brokerScheduler;
    private final ClientIpApi clientIp;
    private final ChatLimitWarnings warnings;
    private final ChatConnectionLimiter connections;
    private final RecordedSubscriptionRegistry subscriptions;

    /** {@code messageBrokerTaskScheduler}는 이 설정을 모아 만드는 프레임워크 구성이 등록하므로 순환을 피하려고 늦게 찾는다. */
    ChatWebSocketConfig(ChatWebSocketProperties properties, ChatOutboundProperties outbound,
                        ChatPresenceService presence,
                        @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler brokerScheduler,
                        ClientIpApi clientIp, Clock clock, RecordedSubscriptionRegistry subscriptions) {
        this.properties = properties;
        this.outbound = outbound;
        this.presence = presence;
        this.brokerScheduler = brokerScheduler;
        this.clientIp = clientIp;
        this.subscriptions = subscriptions;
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

    /**
     * 핸드셰이크에서 확보한 연결 자리를 연결이 끝날 때 반환하고(CH-D055), 받는 속도가 느린 연결은 쌓인 전송 내용이나 보내는 시간이 한도를 넘으면
     * 끊는다(CH-D064). 전송 시간 한도는 Spring 기본값과 같다. Spring은 앞 전송이 끝나지 않은 연결에 다음 프레임을 보내려 할 때만 한도를
     * 검사하므로, 보낼 것이 없으면 시간이 지나도 끊지 않는다.
     */
    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(ChatConnectionSlotHandler::new);
        registration.setSendBufferSizeLimit(outbound.sessionBufferBytes()).setSendTimeLimit(SEND_TIME_LIMIT_MS);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // /queue는 개인 오류(/user/queue/errors → 세션별 /queue/errors-user{세션}, CH-D022)만 쓴다. selector 헤더 필터는 쓰지 않는다
        SimpleBrokerRegistration simpleBroker = registry.enableSimpleBroker("/topic", "/queue");
        simpleBroker.setSelectorHeaderName(null);
        // DISCONNECT 없이 사라진 연결을 알아내려고 heartbeat를 협상한다(CH-D046 (3)). 0,0으로 연결한 클라이언트에는 적용되지 않는다
        long heartbeat = properties.heartbeatInterval().toMillis();
        simpleBroker.setHeartbeatValue(new long[] {heartbeat, heartbeat}).setTaskScheduler(brokerScheduler);
        // 조회 캐시는 브로커가 거부한 구독도 담고 해제 뒤에도 남겨, 거부된 구독에 메시지가 간다. 대신 메시지마다 전체 구독을 조회한다. 조회하는
        // 동안에는 항목이 잠깐 생기므로 전달 오류를 모두 막지는 않는다(CH-D049). 등록 판정은 캐시가 아닌 기록으로 한다(CH-D066)
        registry.setCacheLimit(0);
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
        // 개인 오류 큐의 SUBSCRIBE는 이 채널로 브로커에 간다. 같은 구독 ID를 Topic에 다시 쓴 연결을 잘못 세지 않으려고 알린다(CH-D044)
        registry.configureBrokerChannel().interceptors(new ChatPresenceInterceptor(presence, subscriptions));
    }

    /**
     * 닫히는 중인 연결의 요청 차단(CH-D070), 연결 종료 표시(CH-D067), 구독 등록 확인(CH-D041)과 접속 집계(CH-D044). 보안 인터셉터와의 순서에 기대지 않는다. 인가에서 거부된
     * SUBSCRIBE도 ID 이력에 적힐 수 있지만 그 연결은 끊긴다.
     */
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ClosingSessionFilter(), new SessionEndMarker(),
                new ChatSubscriptionReceiptInterceptor(subscriptions),
                new ChatPresenceInterceptor(presence, subscriptions));
    }

    /**
     * 구독자 전송 전용 실행기(CH-D062). 대기열이 가득 차면 채널이 거부를 받아, 넣으려던 스레드가 직접 보낸다(작업을 버리지 않는다). 대기열만
     * 제한하면 스레드가 끝없이 늘 수 있어 최대 스레드 수를 기본 수와 같게 둔다. 스레드 수와 유휴 회수는 Spring 기본값과 같다.
     *
     * <p>{@code taskExecutor()}가 아니라 실행기를 직접 등록한다. Spring Boot는 공용 {@code applicationTaskExecutor}가 있으면 채널 실행기를
     * 그것으로 바꾸고, 그때 {@code taskExecutor()} 설정은 무시되기 때문이다. 실제로 쓰이는지는 {@code OutboundChannelBacklog}가 기동할 때
     * 확인한다.
     */
    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        int threads = 2 * Runtime.getRuntime().availableProcessors();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("clientOutboundChannel-");
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setQueueCapacity(outbound.queueCapacity());
        registration.executor(executor);
    }

    /** 조회 캐시와 독립된 구독 등록 기록(CH-D066). 집계·구독 등록 확인 인터셉터와 브로커가 같은 인스턴스를 쓴다. */
    @Bean
    static RecordedSubscriptionRegistry chatSubscriptionRegistry() {
        return new RecordedSubscriptionRegistry();
    }

    /**
     * Simple Broker의 구독 registry를 {@link #chatSubscriptionRegistry()}로 바꾼다. 브로커 구성에는 registry를 넣는 설정이 없다. 바꿀 때
     * 브로커가 캐시 한도·selector 헤더 설정을 새 registry에 다시 적용한다. 브로커가 시작하기 전(초기화 직후)에 바꾼다.
     */
    @Bean
    static BeanPostProcessor chatSubscriptionRegistryInstaller(ObjectProvider<RecordedSubscriptionRegistry> registry) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof SimpleBrokerMessageHandler broker) {
                    broker.setSubscriptionRegistry(registry.getObject());
                }
                return bean;
            }
        };
    }

    /** ERROR를 보내지 못한 채 마감이 지난 연결을 닫는다(CH-D070). */
    @Bean
    ChatSessionCloser chatSessionCloser() {
        return new ChatSessionCloser(brokerScheduler, warnings);
    }

    /**
     * STOMP 처리기를 {@link ChatSubProtocolWebSocketHandler}로 바꾼다. 처리기를 고르는 설정이 없어 빈을 만든 직후에 바꾼다. 전송 한도와
     * 하위 프로토콜은 그 뒤 엔드포인트를 등록할 때 Spring이 바뀐 처리기에 넣는다.
     */
    @Bean
    static BeanPostProcessor chatSubProtocolHandlerInstaller(
            @Qualifier("clientInboundChannel") ObjectProvider<SubscribableChannel> inbound,
            @Qualifier("clientOutboundChannel") ObjectProvider<SubscribableChannel> outbound,
            ObjectProvider<ChatSessionCloser> closer) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean.getClass() != SubProtocolWebSocketHandler.class) {
                    return bean;
                }
                ChatSubProtocolWebSocketHandler handler = new ChatSubProtocolWebSocketHandler(inbound.getObject(),
                        outbound.getObject(), closer.getObject());
                handler.setPhase(((SubProtocolWebSocketHandler) bean).getPhase());
                return handler;
            }
        };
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
