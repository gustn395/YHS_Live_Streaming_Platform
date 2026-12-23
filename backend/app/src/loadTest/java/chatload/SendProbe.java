package chatload;

import com.yhs.livestreaming.chat.app.ChatPresenceService;
import com.yhs.livestreaming.chat.app.ChatPresenceStore;
import com.yhs.livestreaming.chat.app.ChatSendCommand;
import com.yhs.livestreaming.chat.app.ChatSendService;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * RF-08 서버 계측. {@link #OPTION}을 준 측정 서버에만 등록되고 운영 코드는 바꾸지 않는다. SEND마다 단계별 시간과 SQL 실행 수를
 * {@link SendTrace}로 모으고, 커넥션 풀 대기와 접속자 수 전체 갱신 시간을 잰다. 계측 비용은 이 옵션을 뺀 실행과 비교해 확인한다.
 */
final class SendProbe implements BeanPostProcessor {

    static final String OPTION = "--chatload.probe=true";
    static final ThreadLocal<SendTrace> CURRENT = new ThreadLocal<>();
    static final String PRESENCE_THREAD = "chat-presence";

    private static final Queue<SendTrace.Row> ROWS = new ConcurrentLinkedQueue<>();
    private static final LongAdder ACQUIRE_TIMEOUTS = new LongAdder();
    static final Refresh REFRESH = new Refresh();
    private static volatile LongestSpan pending = new LongestSpan();

    static long acquireTimeouts() {
        return ACQUIRE_TIMEOUTS.sum();
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        if (bean instanceof HikariDataSource source) {
            watch(source);
            return timed(source);
        }
        if (bean instanceof ChatSendService) {
            return traced(bean);
        }
        if (bean instanceof ChatPresenceStore) {
            return proxy(ChatPresenceStore.class, (method, arguments) -> {
                if (!method.getName().equals("replace")) {
                    return method.invoke(bean, arguments);
                }
                long start = System.nanoTime();
                try {
                    Object value = method.invoke(bean, arguments);
                    REFRESH.written(start, System.nanoTime());
                    return value;
                } catch (InvocationTargetException failure) {
                    REFRESH.failed(start);
                    throw failure;
                }
            });
        }
        return bean;
    }

    private static Object traced(Object service) {
        ProxyFactory factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice((MethodInterceptor) call -> {
            if (!call.getMethod().getName().equals("send")) {
                return call.proceed();
            }
            SendTrace trace = new SendTrace(String.valueOf(((ChatSendCommand) call.getArguments()[0])
                    .clientMessageId()), System.nanoTime());
            CURRENT.set(trace);
            String result = "FAILED";
            try {
                Object value = call.proceed();
                result = String.valueOf(value);
                return value;
            } catch (com.yhs.livestreaming.chat.app.ChatSendRejectedException rejected) {
                result = String.valueOf(rejected.code());
                throw rejected;
            } finally {
                CURRENT.remove();
                ROWS.add(trace.end(result, System.nanoTime()));
            }
        });
        return factory.getProxy();
    }

    // ---- JDBC ----

    private interface Call {
        Object invoke(Method method, Object[] arguments) throws Throwable;
    }

    /** 대상의 예외를 감싸지 않고 그대로 던지는 인터페이스 프록시. */
    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Call call) {
        return (T) Proxy.newProxyInstance(SendProbe.class.getClassLoader(), new Class<?>[] {type},
                (self, method, arguments) -> {
                    try {
                        return call.invoke(method, arguments);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    static DataSource timed(DataSource source) {
        return proxy(DataSource.class, (method, arguments) -> {
            if (!method.getName().equals("getConnection")) {
                return method.invoke(source, arguments);
            }
            long start = System.nanoTime();
            try {
                Connection connection = (Connection) method.invoke(source, arguments);
                SendTrace trace = CURRENT.get();
                if (trace != null) {
                    trace.connection(start, System.nanoTime());
                }
                return timed(connection);
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof SQLTransientConnectionException) {
                    ACQUIRE_TIMEOUTS.increment();
                }
                throw failure;
            }
        });
    }

    private static Connection timed(Connection connection) {
        return proxy(Connection.class, (method, arguments) -> {
            long start = System.nanoTime();
            Object value = method.invoke(connection, arguments);
            if (value instanceof PreparedStatement statement && method.getName().equals("prepareStatement")) {
                return timed(statement, (String) arguments[0]);
            }
            SendTrace trace = CURRENT.get();
            if (trace != null && (method.getName().equals("commit") || method.getName().equals("rollback"))) {
                trace.transactionEnd(start, System.nanoTime());
            }
            return value;
        });
    }

    private static PreparedStatement timed(PreparedStatement statement, String sql) {
        return proxy(PreparedStatement.class, (method, arguments) -> {
            if (!method.getName().startsWith("execute")) {
                return method.invoke(statement, arguments);
            }
            long start = System.nanoTime();
            boolean succeeded = false;
            try {
                Object value = method.invoke(statement, arguments);
                succeeded = true;
                return value;
            } finally {
                long end = System.nanoTime();
                SendTrace trace = CURRENT.get();
                if (trace != null) {
                    trace.sql(sql, start, end, succeeded);
                } else if (Thread.currentThread().getName().equals(PRESENCE_THREAD)) {
                    REFRESH.queried(start, end, succeeded);
                }
            }
        });
    }

    /** 연결을 기다리는 스레드 수를 10ms마다 본다. */
    private static void watch(HikariDataSource source) {
        Thread watcher = new Thread(() -> {
            while (!source.isClosed()) {
                if (source.getHikariPoolMXBean() != null) {
                    pending.sample(System.nanoTime(), source.getHikariPoolMXBean().getThreadsAwaitingConnection());
                }
                try {
                    TimeUnit.MILLISECONDS.sleep(10);
                } catch (InterruptedException stopped) {
                    return;
                }
            }
        }, "chatload-pool-watch");
        watcher.setDaemon(true);
        watcher.start();
    }

    // ---- 접속자 수 전체 갱신 ----

    /** 전용 스레드가 한 전체 갱신: 첫 방송 확인부터 마지막 기록 쓰기까지. 신호를 합치려고 기다리는 시간은 들어가지 않는다. */
    static final class Refresh {

        private long first;
        private long last;
        private long sqlNanos;
        private long storeNanos;
        private int statements;
        private int written;
        private int failed;
        private int failedStatements;

        synchronized void reset() {
            first = 0;
            last = 0;
            sqlNanos = 0;
            storeNanos = 0;
            statements = 0;
            written = 0;
            failed = 0;
            failedStatements = 0;
        }

        synchronized void queried(long from, long to, boolean succeeded) {
            begin(from);
            sqlNanos += to - from;
            statements++;
            failedStatements += succeeded ? 0 : 1;
        }

        synchronized void written(long from, long to) {
            begin(from);
            storeNanos += to - from;
            last = to;
            written++;
            notifyAll();
        }

        /** 실패한 쓰기는 완료 수·저장소 시간·끝 시각에 넣지 않는다. */
        synchronized void failed(long from) {
            begin(from);
            failed++;
            notifyAll();
        }

        private void begin(long from) {
            if (first == 0) {
                first = from;
            }
        }

        /**
         * 쓰기가 실패하면 서버는 그 갱신을 멈추므로 바로 돌아오고, 25초 안에 다 쓰지 못해도 그때까지의 값을 준다. 두 경우 모두 쓴 방송 수가
         * 모자란다.
         */
        synchronized RefreshResult await(int broadcasts) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
            while (written < broadcasts && failed == 0 && System.nanoTime() < deadline) {
                wait(100);
            }
            return new RefreshResult(Math.max(0, last - first) / 1_000, statements, failedStatements, sqlNanos / 1_000,
                    written, failed, storeNanos / 1_000);
        }
    }

    // ---- 명령 ----

    /** {@link ServerMain}의 표준 입력 명령 중 계측 몫. 모르는 명령이면 null이다. */
    static String command(ConfigurableApplicationContext context, String line) throws Exception {
        String[] command = line.split(" ", 2);
        switch (command[0]) {
            case "trace-reset" -> {
                ROWS.clear();
                return "ok";
            }
            case "trace-count" -> {
                return String.valueOf(ROWS.size());
            }
            case "trace" -> {
                List<SendTrace.Row> rows = List.copyOf(ROWS);
                Files.write(Path.of(command[1]), Stream.concat(Stream.of(SendTrace.Row.HEADER),
                        rows.stream().map(SendTrace.Row::csv)).toList());
                return String.valueOf(rows.size());
            }
            case "pool-reset" -> {
                pending = new LongestSpan();
                return "ok";
            }
            // 대기 스레드 최댓값, 끊기지 않고 이어진 최장 대기(ms), 기동 뒤 연결 획득 시간 초과 수
            case "pool" -> {
                return pending.max() + " " + pending.longest() / 1_000_000 + " " + acquireTimeouts();
            }
            case "presence-refresh" -> {
                REFRESH.reset();
                context.getBean(ChatPresenceService.class).requestRefresh();
                return REFRESH.await(Integer.parseInt(command[1])).text();
            }
            default -> {
                return null;
            }
        }
    }
}
