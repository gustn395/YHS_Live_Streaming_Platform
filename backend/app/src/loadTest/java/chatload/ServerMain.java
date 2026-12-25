package chatload;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.yhs.livestreaming.LiveStreamingApplication;
import com.yhs.livestreaming.chat.app.ChatDeliveryBacklog;
import com.yhs.livestreaming.chat.app.ChatMessageLockTimeoutException;
import com.yhs.livestreaming.chat.app.ChatMessageRepository;
import com.yhs.livestreaming.chat.app.ChatOutboundProperties;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.util.ClassUtils;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.WebSocketMessageBrokerStats;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.messaging.SubProtocolWebSocketHandler;

/**
 * 실제 애플리케이션을 별도 프로세스로 띄우고 표준 입력의 명령에 답한다. 127.0.0.1에만 연다. 운영 코드는 그대로 쓰며, 다른 점은 이 클래스 안에만 있다:
 * 인자로 준 조회 캐시 한도를 떠 있는 브로커에 적용하고(비교 측정용), 방송별 저장 잠금(Advisory Lock) 획득 호출의 소요 시간을 잰다. 과부하
 * 판정의 서버 쪽 근거(CH-D065)로 과부하 거부·잠금 대기 초과·호출 스레드 직접 전송·한도 초과로 끊은 연결을 세고, 대기열이 길면 스레드 덤프를 남긴다.
 * 표준 입력이 닫히면(부모 종료) 스스로 끝난다.
 */
public final class ServerMain {

    /** 로그와 섞이지 않게 명령의 답 앞에 붙인다. */
    static final String REPLY = "##chatload ";

    private static volatile LatencyHistogram lockCalls = new LatencyHistogram();
    private static final LongAdder LOCK_TIMEOUTS = new LongAdder();
    private static final LongAdder OVERLOAD_REJECTIONS = new LongAdder();
    private static final LongAdder DIRECT_DELIVERIES = new LongAdder();
    private static final LimitCloses LIMIT_CLOSES = new LimitCloses();
    private static volatile int rejectThreshold = Integer.MAX_VALUE;

    private ServerMain() {
    }

    public static void main(String[] args) throws Exception {
        int cacheLimit = Integer.parseInt(args[0]);
        SpringApplication application = new SpringApplication(LiveStreamingApplication.class);
        application.addInitializers(context -> {
            GenericApplicationContext beans = (GenericApplicationContext) context;
            beans.registerBean("chatloadLockTimer", LockTimer.class, LockTimer::new);
            beans.registerBean("chatloadOverloadCounter", OverloadCounter.class, OverloadCounter::new);
            beans.registerBean("chatloadConnections", ConnectionIndex.class, ConnectionIndex::new);
            if (Arrays.asList(args).contains(SendProbe.OPTION)) {
                beans.registerBean("chatloadSendProbe", SendProbe.class, SendProbe::new);
            }
        });
        List<String> options = new ArrayList<>(Arrays.asList(args).subList(2, args.length));
        options.addAll(List.of("--server.address=127.0.0.1", "--server.port=0",
                // MediaMTX 없이 띄우므로 송출이 없는 LIVE 방송을 중단·종료시키는 작업을 끈다(측정 조건으로 기록한다)
                "--broadcast.auto-end.enabled=false", "--broadcast.reconciliation.enabled=false",
                "--streaming.reconciliation.enabled=false", "--donation.reconciliation.enabled=false",
                "--donation.outbox.enabled=false"));
        ConfigurableApplicationContext context = application.run(options.toArray(String[]::new));

        SimpleBrokerMessageHandler broker = context.getBean(SimpleBrokerMessageHandler.class);
        DefaultSubscriptionRegistry registry = (DefaultSubscriptionRegistry) broker.getSubscriptionRegistry();
        if (cacheLimit != registry.getCacheLimit()) {
            broker.setCacheLimit(cacheLimit);
        }
        ThreadPoolTaskExecutor inbound = context.getBean("clientInboundChannelExecutor", ThreadPoolTaskExecutor.class);
        ThreadPoolTaskExecutor outbound = context.getBean("clientOutboundChannelExecutor", ThreadPoolTaskExecutor.class);
        rejectThreshold = context.getBean(ChatOutboundProperties.class).sendRejectThreshold();
        countDirectDeliveries(outbound.getThreadPoolExecutor());
        readLimitCloses();
        ThreadDumps dumps = new ThreadDumps(Path.of(args[1]));
        ResourceSampler sampler = new ResourceSampler(inbound::getQueueSize, outbound::getQueueSize,
                inbound::getActiveCount, outbound::getActiveCount,
                queue -> dumps.sampled(queue, System.nanoTime())).start();

        reply("ready " + ((WebServerApplicationContext) context).getWebServer().getPort() + " "
                + registry.getCacheLimit());
        BufferedReader commands = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = commands.readLine(); line != null; line = commands.readLine()) {
            String[] command = line.split(" ");
            switch (command[0]) {
                case "token" -> reply(token(context, Long.parseLong(command[1])));
                case "lock-reset" -> {
                    lockCalls = new LatencyHistogram();
                    reply("ok");
                }
                case "lock" -> reply(lockStatistics(lockCalls));
                case "samples" -> reply(sampler.csv());
                case "counters" -> reply("overloadRejections=" + OVERLOAD_REJECTIONS.sum() + " lockTimeouts="
                        + LOCK_TIMEOUTS.sum() + " directDeliveries=" + DIRECT_DELIVERIES.sum() + " limitCloses="
                        + context.getBean(WebSocketMessageBrokerStats.class).getWebSocketSessionStats()
                                .getLimitExceededSessions() + " threadDumps=" + dumps.count() + " threadDumpAttempts="
                        + dumps.attempts() + " threadDumpMs=" + dumps.totalMillis()
                        + " inboundQueue=" + inbound.getQueueSize() + " outboundQueue="
                        + outbound.getQueueSize() + " inboundActive=" + inbound.getActiveCount() + " outboundActive="
                        + outbound.getActiveCount());
                case "queue-capacity" -> reply(String.valueOf(
                        context.getBean(ChatOutboundProperties.class).queueCapacity()));
                case "limit-closes" -> reply(LIMIT_CLOSES.byConnection().entrySet().stream()
                        .map(closed -> closed.getKey() + "=" + closed.getValue()).collect(Collectors.joining(" ")));
                case "sessions" -> reply(String.valueOf(context.getBean(WebSocketMessageBrokerStats.class)
                        .getWebSocketSessionStats().getWebSocketSessions()));
                case "registered" -> reply(registered(registry, command[1]));
                default -> {
                    String answer = SendProbe.command(context, line);
                    reply(answer == null ? "unknown" : answer);
                }
            }
        }
        System.exit(0);
    }

    static void record(LatencyHistogram histogram, long nanos) {
        synchronized (histogram) {
            histogram.record(nanos);
        }
    }

    /** "호출 수 p50 p95 p99 최댓값"(ns). 읽는 동안 기록을 막아 모두 같은 표본의 값이다. */
    static String lockStatistics(LatencyHistogram histogram) {
        synchronized (histogram) {
            return histogram.count() + " " + histogram.percentileNanos(50) + " " + histogram.percentileNanos(95) + " "
                    + histogram.percentileNanos(99) + " " + histogram.maxNanos();
        }
    }

    /**
     * 대기열이 가득 차면 채널이 이 거부를 받아 부른 스레드에서 바로 보낸다. 거부만 세고 동작은 그대로 둔다. 전달마다 하는 일은 늘지 않는다.
     */
    private static void countDirectDeliveries(ThreadPoolExecutor outbound) {
        RejectedExecutionHandler original = outbound.getRejectedExecutionHandler();
        outbound.setRejectedExecutionHandler((task, pool) -> {
            DIRECT_DELIVERIES.increment();
            original.rejectedExecution(task, pool);
        });
    }

    /** Spring이 한도 초과로 연결을 끊을 때 남기는 경고를 읽는다. 로그 설정은 바꾸지 않는다. */
    private static void readLimitCloses() {
        AppenderBase<ILoggingEvent> reader = new AppenderBase<>() {
            @Override
            protected void append(ILoggingEvent event) {
                LIMIT_CLOSES.logged(event.getFormattedMessage());
            }
        };
        reader.start();
        ((Logger) LoggerFactory.getLogger(SubProtocolWebSocketHandler.class)).addAppender(reader);
    }

    private static void reply(String text) {
        System.out.println(REPLY + text);
        System.out.flush();
    }

    /** 로그인 세션(하루)과 Access Token을 만든다. */
    private static String token(ConfigurableApplicationContext context, long memberId) {
        String sid = ("Load" + memberId + "Sid" + "x".repeat(48)).substring(0, 43);
        Instant expiresAt = Instant.now().plus(Duration.ofDays(1));
        context.getBean(LoginSessionStore.class)
                .create(new NewLoginSession(sid, memberId, "%064x".formatted(memberId), expiresAt));
        return context.getBean(AccessTokenIssuer.class).issue(memberId, "USER", sid, expiresAt).value();
    }

    /** 그 Destination에 실제로 등록된 "세션 ID/구독 ID"(공백 구분). 조회 캐시를 거치지 않고 등록 원본을 읽는다. */
    private static String registered(DefaultSubscriptionRegistry registry, String destination) throws Exception {
        StringBuilder found = new StringBuilder();
        // 운영 registry는 DefaultSubscriptionRegistry를 상속하므로(CH-D066) 필드는 상위 클래스에서 찾는다
        Field sessionRegistry = DefaultSubscriptionRegistry.class.getDeclaredField("sessionRegistry");
        sessionRegistry.setAccessible(true);
        Map<?, ?> sessions = (Map<?, ?>) read(sessionRegistry.get(registry), "sessions");
        for (Map.Entry<?, ?> session : sessions.entrySet()) {
            Map<?, ?> subscriptions = (Map<?, ?>) read(session.getValue(), "subscriptionMap");
            for (Map.Entry<?, ?> subscription : subscriptions.entrySet()) {
                if (destination.equals(read(subscription.getValue(), "destination"))) {
                    found.append(session.getKey()).append('/').append(subscription.getKey()).append(' ');
                }
            }
        }
        return found.toString();
    }

    private static Object read(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    /**
     * {@link ChatMessageRepository#lockBroadcast} 호출이 돌아올 때까지의 시간을 잰다. 잠금 대기뿐 아니라 DB 왕복도 들어간 값이다. 순서를
     * 정하지 않은 후처리기라 트랜잭션·예외 변환 프록시보다 바깥에 놓인다.
     */
    static final class LockTimer implements BeanPostProcessor {

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            if (!(bean instanceof ChatMessageRepository)) {
                return bean;
            }
            return Proxy.newProxyInstance(bean.getClass().getClassLoader(), new Class<?>[] {ChatMessageRepository.class},
                    (proxy, method, arguments) -> {
                        boolean lock = method.getName().equals("lockBroadcast");
                        LatencyHistogram histogram = lockCalls; // 호출 중에 lock-reset이 와도 시작한 쪽에 적는다
                        long start = System.nanoTime();
                        try {
                            return method.invoke(bean, arguments);
                        } catch (InvocationTargetException failure) {
                            if (failure.getCause() instanceof ChatMessageLockTimeoutException) {
                                LOCK_TIMEOUTS.increment();
                            }
                            throw failure.getCause();
                        } finally {
                            if (lock) {
                                ServerMain.record(histogram, System.nanoTime() - start);
                            }
                        }
                    });
        }
    }

    /**
     * 과부하로 거부된 SEND를 센다. 운영 정책은 SEND마다 대기 수를 한 번 읽어 기준 이상이면 거부하므로, 정책에 넘겨준 바로 그 값으로 센다. 기동 검증이
     * 빠지지 않도록 원래 객체의 인터페이스를 모두 그대로 잇는다.
     */
    static final class OverloadCounter implements BeanPostProcessor {

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            if (!(bean instanceof ChatDeliveryBacklog)) {
                return bean;
            }
            return Proxy.newProxyInstance(bean.getClass().getClassLoader(), ClassUtils.getAllInterfaces(bean),
                    (proxy, method, arguments) -> {
                        try {
                            Object value = method.invoke(bean, arguments);
                            if (method.getName().equals("pendingDeliveries") && (int) value >= rejectThreshold) {
                                OVERLOAD_REJECTIONS.increment();
                            }
                            return value;
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
        }
    }

    /** 연결이 성립할 때 서버 세션 ID와 도구의 연결 번호를 맞춰 적는다. 메시지 처리에는 끼어들지 않는다. */
    static final class ConnectionIndex implements WebSocketMessageBrokerConfigurer {

        @Override
        public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
            registration.addDecoratorFactory(handler -> new WebSocketHandlerDecorator(handler) {
                @Override
                public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                    String index = session.getHandshakeHeaders().getFirst(StompConnection.INDEX_HEADER);
                    if (index != null) {
                        LIMIT_CLOSES.connected(session.getId(), Integer.parseInt(index));
                    }
                    super.afterConnectionEstablished(session);
                }
            });
        }
    }
}
