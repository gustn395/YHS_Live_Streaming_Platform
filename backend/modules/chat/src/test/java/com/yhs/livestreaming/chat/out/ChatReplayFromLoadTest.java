package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import com.sun.management.OperatingSystemMXBean;
import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.app.ChatErrorCode;
import com.yhs.livestreaming.chat.app.ChatHistoryProperties;
import com.yhs.livestreaming.chat.app.ChatHistoryService;
import com.yhs.livestreaming.chat.app.ChatRetentionProperties;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.lang.management.ManagementFactory;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongConsumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 동시 {@code from} 조회가 기존 조회·저장에 주는 영향 측정(CodeRabbit 지적, Issue #279). 환경변수 {@code CHAT_REPLAY_LOAD_MEASUREMENT=true}일 때만
 * 실행하고 출력은 regression-log에 옮긴다. 시간은 단언하지 않는다.
 *
 * <p>기존 요청(최신 조회·after 조회·저장)은 종류마다 1초에 {@value #RATE}건을 정해진 시각에 보낸다. 앞 요청이 늦어도 다음 요청을 미루지 않는다. 지연은
 * 실제로 보낸 시각부터 잰다. 정해진 시각부터 재면 Windows 타이머 간격(약 16ms)만큼 늦게 깨어난 시간이 섞인다. {@code from}은 작업자마다 쉬지 않고 되풀이한다. 운영과 같은 저장소 코드와 기본 HikariCP 설정(최대 10)을 쓰지만
 * HTTP·방송 상태·닉네임 조회는 없고, 부하 발생기와 DB가 같은 PC를 쓴다.
 */
@EnabledIfEnvironmentVariable(named = "CHAT_REPLAY_LOAD_MEASUREMENT", matches = "true")
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatReplayFromLoadTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final int RATE = 50;
    private static final int WARMUP_SECONDS = 3;
    private static final int MEASURE_SECONDS = 10;
    private static final int LIMIT = 31;
    private static final int REJECTED_PAUSE_MILLIS = 200;
    private static final long BIG = 1_000L;
    private static final long RECENT = 2_000L;
    private static final Instant BASE = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-11-01T00:00:00Z");
    /** 회차마다 순서를 바꿔 시간에 따른 변화가 한 단계에 몰리지 않게 한다. */
    private static final List<List<Integer>> ORDERS = List.of(List.of(0, 2, 4, 10, 20, 40), List.of(40, 20, 10, 4, 2, 0),
            List.of(10, 0, 40, 4, 20, 2));

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private record Position(String name, long broadcastId, Instant from, boolean empty) {
    }

    /** 한 종류의 요청. 지연과 그중 커넥션을 얻는 데 걸린 시간(트랜잭션 시작까지)을 함께 모은다. */
    private static final class Samples {
        final List<Long> latency = Collections.synchronizedList(new ArrayList<>());
        final List<Long> acquire = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger completedInWindow = new AtomicInteger();
        final AtomicInteger errors = new AtomicInteger();
        final AtomicInteger rejectedInWindow = new AtomicInteger();

        @Override
        public String toString() {
            return "완료 %d(%.1f/s) 거부 %d 전체 %d 오류 %d p50 %.1f p95 %.1f 최대 %.1f | 커넥션 획득 p50 %.1f p95 %.1f".formatted(
                    completedInWindow.get(), completedInWindow.get() / (double) MEASURE_SECONDS, rejectedInWindow.get(),
                    latency.size(), errors.get(),
                    percentile(latency, 50), percentile(latency, 95), percentile(latency, 100), percentile(acquire, 50),
                    percentile(acquire, 95));
        }
    }

    @Test
    void from_동시_요청이_기존_조회와_저장에_주는_영향을_잰다() throws Exception {
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        print("설정 | 풀 최대 %d, 기존 요청 종류마다 %d/s, 준비 %d초, 측정 %d초, CPU %d",
                dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize(), RATE, WARMUP_SECONDS, MEASURE_SECONDS,
                Runtime.getRuntime().availableProcessors());
        seed();
        jdbc.execute("VACUUM (ANALYZE) chat_messages");
        jdbc.execute("CHECKPOINT");
        List<Position> positions = List.of(new Position("후반 95%", BIG, at(380_000), false),
                new Position("빈 결과", BIG, at(400_000), true));
        run(pool, 0, new Position("버림(준비 직후)", BIG, at(400_000), true), 0);
        for (int round = 0; round < ORDERS.size(); round++) {
            for (Position position : positions) {
                for (int workers : ORDERS.get(round)) {
                    run(pool, round + 1, position, workers);
                }
            }
        }
        // 통계와 VACUUM이 따라오지 않은 새 방송 3만 건
        seed();
        jdbc.execute("VACUUM (ANALYZE) chat_messages");
        insert(500_000, 620_000, "CASE WHEN n % 4 = 0 THEN 2000 ELSE 1 + (n / 4) % 100 + 100 * (n % 4) END", "NULL");
        jdbc.execute("CHECKPOINT");
        Position fresh = new Position("새 데이터 중간 50%", RECENT, at(560_000), false);
        run(pool, 0, new Position("버림(준비 직후)", RECENT, at(560_000), false), 0);
        for (int round = 0; round < ORDERS.size(); round++) {
            for (int workers : ORDERS.get(round)) {
                if (workers == 0 || workers == 10 || workers == 20) {
                    run(pool, round + 1, fresh, workers);
                }
            }
        }
    }

    /**
     * 동시 실행 제한(CH-D083)을 적용한 뒤의 대표 조건. 같은 실행 안에서 from 없음, 20개(제한 없음), 20개(기본 제한)를 비교한다. 거부된 작업자는
     * {@value #REJECTED_PAUSE_MILLIS}ms 쉰 뒤 다시 요청한다.
     */
    @Test
    void 제한을_적용한_from_20개가_기존_조회와_저장에_주는_영향을_잰다() throws Exception {
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        int limit = new ChatHistoryProperties(null).fromMaxConcurrent();
        seed();
        jdbc.execute("VACUUM (ANALYZE) chat_messages");
        jdbc.execute("CHECKPOINT");
        Position late = new Position("후반 95%", BIG, at(380_000), false);
        run(pool, 0, new Position("버림(준비 직후)", BIG, at(380_000), false), 0);
        List<int[]> stages = List.of(new int[] {0, 0}, new int[] {20, 0}, new int[] {20, limit});
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < stages.size(); i++) {
                int[] stage = stages.get((i + round) % stages.size());
                run(pool, round + 1, late, stage[0], stage[1]);
            }
        }
    }

    private void run(HikariPoolMXBean pool, int round, Position position, int workers) throws Exception {
        run(pool, round, position, workers, 0);
    }

    /** 운영 서비스. 방송과 닉네임은 고정값이고 만료 기준은 {@link #CUTOFF}와 같다. 커넥션을 얻은 시각을 {@code acquired}로 알린다. */
    private ChatHistoryService limitedService(int limit, ThreadLocal<LongConsumer> acquired) {
        BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class, withSettings().stubOnly());
        given(broadcasts.findStatus(anyLong())).willReturn(Optional.of(
                new BroadcastStatusView(BIG, 1L, BroadcastState.ENDED, null, "a".repeat(32))));
        MemberQueryApi members = mock(MemberQueryApi.class, withSettings().stubOnly());
        given(members.findAllByIds(anyCollection())).willAnswer(call -> call.<Collection<Long>>getArgument(0).stream()
                .map(id -> new MemberSummary(id, "시청자", "USER", MemberAccountStatus.ACTIVE)).toList());
        PlatformTransactionManager timed = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                TransactionStatus status = transactionManager.getTransaction(definition);
                acquired.get().accept(System.nanoTime());
                return status;
            }

            @Override
            public void commit(TransactionStatus status) {
                transactionManager.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };
        return new ChatHistoryService(repository, broadcasts, members, new ChatRetentionProperties(Duration.ofDays(30)),
                new ChatHistoryProperties(limit), timed, Clock.fixed(CUTOFF.plus(Duration.ofDays(30)), ZoneOffset.UTC));
    }

    /** @param limit 0이면 제한 없이 저장소를 직접 부른다 */
    private void run(HikariPoolMXBean pool, int round, Position position, int workers, int limit) throws Exception {
        ThreadLocal<LongConsumer> connectionAcquired = new ThreadLocal<>();
        ChatHistoryService limited = limit == 0 ? null : limitedService(limit, connectionAcquired);
        long start = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
        long windowStart = start + TimeUnit.SECONDS.toNanos(WARMUP_SECONDS);
        long windowEnd = windowStart + TimeUnit.SECONDS.toNanos(MEASURE_SECONDS);
        Samples latest = new Samples();
        Samples after = new Samples();
        Samples save = new Samples();
        Samples from = new Samples();
        AtomicLong sequence = new AtomicLong();
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        TransactionTemplate write = new TransactionTemplate(transactionManager);
        ExecutorService requests = Executors.newCachedThreadPool();
        ExecutorService load = Executors.newCachedThreadPool();
        ExecutorService control = Executors.newCachedThreadPool();
        AtomicInteger stop = new AtomicInteger();
        long[] dbCpu = new long[2];
        List<int[]> poolSamples = new ArrayList<>();
        List<int[]> dbSamples = new ArrayList<>();
        List<Double> hostCpu = new ArrayList<>();
        try {
            for (int i = 0; i < workers; i++) {
                load.submit(() -> {
                    waitUntil(start);
                    while (stop.get() == 0) {
                        long began = System.nanoTime();
                        if (limited != null) {
                            boolean rejected = attempt(from, began, windowStart, windowEnd, true, acquired -> {
                                connectionAcquired.set(acquired);
                                if (limited.findHistoryFrom(position.broadcastId(), position.from(), LIMIT - 1).items().isEmpty()
                                        != position.empty()) {
                                    throw new IllegalStateException("예상과 다른 결과");
                                }
                            });
                            if (rejected) {
                                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(REJECTED_PAUSE_MILLIS));
                            }
                            continue;
                        }
                        attempt(from, began, windowStart, windowEnd, true, acquired -> readOnly.executeWithoutResult(status -> {
                            acquired.accept(System.nanoTime());
                            List<Long> ids = repository.findFirstVisibleIdFrom(position.broadcastId(), position.from(), CUTOFF)
                                    .map(first -> repository.findHistoryAfter(position.broadcastId(), first - 1, CUTOFF, LIMIT)
                                            .stream().map(ChatMessage::getId).toList()).orElseGet(List::of);
                            if (ids.isEmpty() != position.empty()) {
                                throw new IllegalStateException("예상과 다른 결과: " + ids.size());
                            }
                        }));
                    }
                });
            }
            List<java.util.concurrent.Future<?>> senders = new ArrayList<>();
            senders.add(control.submit(() -> send(requests, start, 0, windowStart, windowEnd, latest, acquired ->
                    readOnly.executeWithoutResult(status -> {
                        acquired.accept(System.nanoTime());
                        repository.findHistory(1 + sequence.incrementAndGet() % 400, null, CUTOFF, LIMIT);
                    }))));
            senders.add(control.submit(() -> send(requests, start, 1, windowStart, windowEnd, after, acquired ->
                    readOnly.executeWithoutResult(status -> {
                        acquired.accept(System.nanoTime());
                        repository.findHistoryAfter(1 + sequence.incrementAndGet() % 400, 200_000, CUTOFF, LIMIT);
                    }))));
            senders.add(control.submit(() -> send(requests, start, 2, windowStart, windowEnd, save, acquired ->
                    write.executeWithoutResult(status -> {
                        acquired.accept(System.nanoTime());
                        long n = sequence.incrementAndGet();
                        repository.append(ChatMessage.text(1 + n % 400, n % 1000, UUID.randomUUID(), MessageContent.of("메시지"),
                                at(700_000)));
                    }))));
            senders.add(control.submit(() -> {
                waitUntil(windowStart);
                while (System.nanoTime() < windowEnd) {
                    poolSamples.add(new int[] {pool.getActiveConnections(), pool.getThreadsAwaitingConnection()});
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
            }));
            senders.add(control.submit(() -> {
                sampleDatabase(windowStart, windowEnd, dbSamples, hostCpu);
                return null;
            }));
            waitUntil(windowStart);
            dbCpu[0] = databaseCpuMicros();
            long cpuFrom = System.nanoTime();
            waitUntil(windowEnd);
            dbCpu[1] = databaseCpuMicros();
            double cores = (dbCpu[1] - dbCpu[0]) * 1_000.0 / (System.nanoTime() - cpuFrom);
            for (var sender : senders) {
                sender.get(60, TimeUnit.SECONDS);
            }
            // 측정 구간에 보낸 기존 요청이 모두 끝날 때까지 from 부하를 유지한다
            requests.shutdown();
            assertThat(requests.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
            stop.set(1);
            load.shutdown();
            assertThat(load.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
            String key = "%s | %d회 | from %d%s".formatted(position.name(), round, workers, limit == 0 ? "" : "(제한 " + limit + ")");
            print("%s | 최신 | %s", key, latest);
            print("%s | after | %s", key, after);
            print("%s | 저장 | %s", key, save);
            print("%s | from | %s", key, from);
            print("%s | 자원 | 풀 active %s, pending %s | DB 실행 중(대기 없음) %s, 잠금 대기 %s, IO·LWLock·기타 대기 %s | DB CPU %.1f코어, PC CPU %.0f%%",
                    key, column(poolSamples, 0), column(poolSamples, 1), column(dbSamples, 0), column(dbSamples, 1),
                    column(dbSamples, 2), cores, 100 * hostCpu.stream().mapToDouble(Double::doubleValue).average().orElse(-1));
        } finally {
            stop.set(1);
            requests.shutdownNow();
            load.shutdownNow();
            control.shutdownNow();
        }
    }

    private interface Work {
        void run(LongConsumer acquired);
    }

    /** 종류마다 보내는 시각을 어긋나게 해 세 종류가 한꺼번에 몰리지 않게 한다. */
    private static void send(ExecutorService requests, long start, int offset, long windowStart, long windowEnd, Samples samples,
                             Work work) {
        long interval = TimeUnit.SECONDS.toNanos(1) / RATE;
        for (long due = start + offset * interval / 3; due < windowEnd; due += interval) {
            waitUntil(due);
            long sent = System.nanoTime();
            requests.submit(() -> attempt(samples, sent, windowStart, windowEnd, false, work));
        }
    }

    /** 기존 요청은 측정 구간에 보낸 것을, from은 측정 구간에 끝난 것을 표본으로 삼는다. 한도로 거부되면 참이고 지연 표본에 넣지 않는다. */
    private static boolean attempt(Samples samples, long began, long windowStart, long windowEnd, boolean byCompletion, Work work) {
        long[] acquired = {0};
        long entered = System.nanoTime();
        boolean failed = false;
        try {
            work.run(at -> acquired[0] = at);
        } catch (BusinessException rejected) {
            if (rejected.errorCode() != ChatErrorCode.HISTORY_BUSY) {
                throw rejected;
            }
            long now = System.nanoTime();
            if (now >= windowStart && now < windowEnd) {
                samples.rejectedInWindow.incrementAndGet();
            }
            return true;
        } catch (RuntimeException failure) {
            failed = true;
            print("오류 | %s", failure);
        }
        long ended = System.nanoTime();
        boolean completedInWindow = ended >= windowStart && ended < windowEnd;
        if (failed) {
            samples.errors.incrementAndGet();
        } else if (completedInWindow) {
            samples.completedInWindow.incrementAndGet();
        }
        if (byCompletion ? completedInWindow : began >= windowStart && began < windowEnd) {
            samples.latency.add(ended - began);
            samples.acquire.add((acquired[0] == 0 ? ended : acquired[0]) - entered);
        }
        return false;
    }

    /** 풀을 거치지 않는 연결로 DB의 실행 상태를 본다. 대기 없음은 CPU를 쓰거나 CPU 차례를 기다리는 상태다. */
    private static void sampleDatabase(long windowStart, long windowEnd, List<int[]> samples, List<Double> hostCpu) throws Exception {
        OperatingSystemMXBean system = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {
            waitUntil(windowStart);
            system.getCpuLoad();
            while (System.nanoTime() < windowEnd) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
                try (ResultSet row = statement.executeQuery("SELECT count(*) FILTER (WHERE wait_event_type IS NULL), "
                        + "count(*) FILTER (WHERE wait_event_type = 'Lock'), count(*) FILTER (WHERE wait_event_type NOT IN "
                        + "('Lock', 'Client')) FROM pg_stat_activity WHERE state = 'active' AND backend_type = 'client backend' "
                        + "AND pid <> pg_backend_pid()")) {
                    row.next();
                    samples.add(new int[] {row.getInt(1), row.getInt(2), row.getInt(3)});
                }
                hostCpu.add(system.getCpuLoad());
            }
        }
    }

    private static long databaseCpuMicros() throws Exception {
        String stat = postgres.execInContainer("cat", "/sys/fs/cgroup/cpu.stat").getStdout();
        return Long.parseLong(stat.lines().filter(line -> line.startsWith("usage_usec")).findFirst().orElseThrow().split(" ")[1]);
    }

    /** 인덱스 측정(regression-log 5.1절)과 같은 50만 건. 채택한 인덱스는 마이그레이션이 만든 그대로 둔다. */
    private void seed() {
        jdbc.execute("ALTER TABLE chat_messages SET (autovacuum_enabled = false)");
        jdbc.execute("TRUNCATE chat_messages RESTART IDENTITY");
        insert(0, 500_000, "CASE WHEN n % 4 = 0 AND n < 400000 THEN 1000 ELSE 1 + (n / 4) % 100 + 100 * (n % 4) END",
                "CASE WHEN (n / 4) % 20 = 3 THEN '" + BASE + "'::timestamptz END");
    }

    private void insert(int fromN, int toN, String broadcast, String deletedAt) {
        jdbc.update("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at, "
                + "deleted_at) SELECT " + broadcast + ", n % 1000, gen_random_uuid(), 'TEXT', repeat('메시지', 1 + n % 10), "
                + "?::timestamptz + (CASE WHEN n BETWEEN 320000 AND 323999 THEN 320000 ELSE n END) * interval '100 milliseconds', "
                + deletedAt + " FROM generate_series(?, ?) n", BASE.toString(), fromN, toN - 1);
    }

    private static Instant at(int n) {
        return BASE.plusMillis(n * 100L);
    }

    private static void waitUntil(long nanoTime) {
        for (long left = nanoTime - System.nanoTime(); left > 0; left = nanoTime - System.nanoTime()) {
            LockSupport.parkNanos(left);
        }
    }

    /** 표본의 p50/p95/최대. */
    private static String column(List<int[]> samples, int index) {
        int[] sorted = samples.stream().mapToInt(sample -> sample[index]).sorted().toArray();
        return sorted.length == 0 ? "-" : "%d/%d/%d".formatted(sorted[(sorted.length - 1) / 2],
                sorted[(int) Math.ceil(sorted.length * 0.95) - 1], sorted[sorted.length - 1]);
    }

    private static double percentile(List<Long> nanos, int percent) {
        long[] sorted = nanos.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(sorted);
        return sorted.length == 0 ? Double.NaN : sorted[(int) Math.ceil(sorted.length * percent / 100.0) - 1] / 1_000_000.0;
    }

    private static void print(String format, Object... values) {
        System.out.println("[from 부하] " + format.formatted(values));
    }
}
