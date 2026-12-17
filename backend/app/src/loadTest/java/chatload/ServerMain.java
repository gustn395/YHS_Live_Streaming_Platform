package chatload;

import com.yhs.livestreaming.LiveStreamingApplication;
import com.yhs.livestreaming.chat.app.ChatMessageRepository;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.messaging.simp.broker.DefaultSubscriptionRegistry;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 실제 애플리케이션을 별도 프로세스로 띄우고 표준 입력의 명령에 답한다. 127.0.0.1에만 연다. 운영 코드는 그대로 쓰며, 다른 점은 이 클래스 안에만 있다:
 * 인자로 준 조회 캐시 한도를 떠 있는 브로커에 적용하고(비교 측정용), 방송별 저장 잠금(Advisory Lock) 획득 호출의 소요 시간을 잰다.
 * 표준 입력이 닫히면(부모 종료) 스스로 끝난다.
 */
public final class ServerMain {

    /** 로그와 섞이지 않게 명령의 답 앞에 붙인다. */
    static final String REPLY = "##chatload ";

    private static volatile LatencyHistogram lockCalls = new LatencyHistogram();

    private ServerMain() {
    }

    public static void main(String[] args) throws Exception {
        int cacheLimit = Integer.parseInt(args[0]);
        SpringApplication application = new SpringApplication(LiveStreamingApplication.class);
        application.addInitializers(context -> ((GenericApplicationContext) context)
                .registerBean("chatloadLockTimer", LockTimer.class, LockTimer::new));
        ConfigurableApplicationContext context = application.run("--server.address=127.0.0.1", "--server.port=0",
                // MediaMTX 없이 띄우므로 송출이 없는 LIVE 방송을 중단·종료시키는 작업을 끈다(측정 조건으로 기록한다)
                "--broadcast.auto-end.enabled=false", "--broadcast.reconciliation.enabled=false",
                "--streaming.reconciliation.enabled=false");

        SimpleBrokerMessageHandler broker = context.getBean(SimpleBrokerMessageHandler.class);
        DefaultSubscriptionRegistry registry = (DefaultSubscriptionRegistry) broker.getSubscriptionRegistry();
        if (cacheLimit != registry.getCacheLimit()) {
            broker.setCacheLimit(cacheLimit);
        }
        ThreadPoolTaskExecutor inbound = context.getBean("clientInboundChannelExecutor", ThreadPoolTaskExecutor.class);
        ThreadPoolTaskExecutor outbound = context.getBean("clientOutboundChannelExecutor", ThreadPoolTaskExecutor.class);
        ResourceSampler sampler = new ResourceSampler(inbound::getQueueSize, outbound::getQueueSize).start();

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
                case "registered" -> reply(registered(registry, command[1]));
                default -> reply("unknown");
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
        Map<?, ?> sessions = (Map<?, ?>) read(read(registry, "sessionRegistry"), "sessions");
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
                            throw failure.getCause();
                        } finally {
                            if (lock) {
                                ServerMain.record(histogram, System.nanoTime() - start);
                            }
                        }
                    });
        }
    }
}
