package chatload;

import chatload.Rf08Main.Report;
import chatload.SendPlan.Shape;
import chatload.SendTrace.Row;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 같은 방송 집중·여러 방송 분산 전송. 방송 20개, 연결 100개(방송마다 구독 5개), 회원 100명이 돌아가며 초당 80건이고 메시지마다
 * 구독자 5명이 받는다. 두 경우는 메시지를 보내는 방송만 다르다. 그래서 집중에서는 받는 연결이 5개뿐이고 연결마다 받는 양이 20배다.
 */
final class SendRun implements StompConnection.Listener {

    static final int BROADCASTS = 20;
    static final int CONNECTIONS = 100;
    static final int RATE = 80;
    private static final int EXISTING_PER_BROADCAST = 5_000;
    private static final long SECOND = 1_000_000_000L;
    private static final long WARMUP_LIMIT_MILLIS = 10_000;

    record Tally(int missing, int duplicated, int unexpected) {
    }

    /** 메시지 x 연결의 수신 수를 받아야 할 연결과 맞춰 본다. */
    static final class Receipts {

        private final Shape shape;
        private final int messages;
        private final AtomicIntegerArray counts;

        Receipts(Shape shape, int messages) {
            this.shape = shape;
            this.messages = messages;
            counts = new AtomicIntegerArray(messages * CONNECTIONS);
        }

        void add(int message, int connection) {
            counts.incrementAndGet(message * CONNECTIONS + connection);
        }

        Tally tally() {
            int missing = 0;
            int duplicated = 0;
            int unexpected = 0;
            for (int m = 0; m < messages; m++) {
                for (int c = 0; c < CONNECTIONS; c++) {
                    int count = counts.get(m * CONNECTIONS + c);
                    boolean target = SendPlan.subscription(c, BROADCASTS) == SendPlan.target(shape, m, BROADCASTS);
                    missing += target && count == 0 ? 1 : 0;
                    duplicated += target && count > 1 ? 1 : 0;
                    unexpected += !target && count > 0 ? 1 : 0;
                }
            }
            return new Tally(missing, duplicated, unexpected);
        }
    }

    private final Shape shape;
    private final boolean probe;
    private final int warmup;
    private final int measure;
    private final int collect;
    private final AtomicLongArray sentAt;
    private final Receipts warmed;
    final Receipts measured;
    /** 수신 집계의 마감({@link System#nanoTime()}). 정하기 전에는 null이다. */
    private volatile Long deadline;
    final List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
    final List<String> failures = Collections.synchronizedList(new ArrayList<>());

    SendRun(Shape shape, boolean probe, int warmup, int measure, int collect) {
        this.shape = shape;
        this.probe = probe;
        this.warmup = warmup;
        this.measure = measure;
        this.collect = collect;
        sentAt = new AtomicLongArray(RATE * measure);
        warmed = new Receipts(shape, RATE * warmup);
        measured = new Receipts(shape, RATE * measure);
    }

    Report execute(LoadEnvironment environment, Path directory) throws Exception {
        try (LoadSession session = new LoadSession(environment, 0, CONNECTIONS, directory.resolve("server.log"),
                probe ? new String[] {SendProbe.OPTION} : new String[0])) {
            long[] broadcasts = new long[BROADCASTS];
            for (int i = 0; i < BROADCASTS; i++) {
                broadcasts[i] = environment.liveBroadcast(session.owner);
                environment.existingMessages(broadcasts[i], session.owner, EXISTING_PER_BROADCAST);
            }
            session.open(CONNECTIONS, this, connection -> {
                connection.subscribe("e", "/user/queue/errors");
                connection.subscribeConfirmed("t",
                        "/topic/chat/" + broadcasts[SendPlan.subscription(connection.index, BROADCASTS)]);
            });
            LoadSession.requireTokens(session.tokensExpireAt(), java.time.Instant.now(),
                    warmup + measure + collect + 10L + WARMUP_LIMIT_MILLIS / 1_000);
            send(session, broadcasts, SendSchedule.create(RATE, warmup, CONNECTIONS, 1), true);
            String unfinished = warmupProblem(probe ? () -> Long.parseLong(session.server.command("trace-count")) : null,
                    WARMUP_LIMIT_MILLIS);
            if (unfinished != null) {
                Report aborted = new Report();
                aborted.require(false, "워밍업이 끝나지 않아 본 측정을 하지 않음: " + unfinished);
                return aborted;
            }
            Thread.sleep(2_000); // 전송 제한 창이 비기 시작할 시간. 워밍업의 완료는 위에서 확인했다
            if (probe) {
                session.server.command("trace-reset");
                session.server.command("pool-reset");
            }
            session.server.command("lock-reset");
            long postgres = environment.postgresCpuMicros();
            long wallStart = System.currentTimeMillis();
            UUID[] ids = send(session, broadcasts, SendSchedule.create(RATE, measure, CONNECTIONS, 2), false);
            collect(session.connections);
            postgres = environment.postgresCpuMicros() - postgres;
            Report report = new Report();
            judge(report, session, ids, stored(environment));
            resources(report, session, wallStart, postgres);
            if (probe) {
                Path trace = directory.resolve("trace.csv").toAbsolutePath();
                session.server.command("trace " + trace);
                steps(report, Files.readAllLines(trace).stream().skip(1).map(Row::parse).toList());
                String[] pool = session.server.command("pool").split(" ");
                report.add("pool_pending_max", Double.parseDouble(pool[0]));
                report.add("pool_pending_longest_ms", Double.parseDouble(pool[1]));
                report.require(pool[2].equals("0"), "DB 연결 획득 시간 초과 " + pool[2] + "건");
            }
            return report;
        }
    }

    /** 마감까지 기다린 뒤 처리 중인 콜백이 끝나면 돌아온다. 마감 뒤에 받은 것은 세지 않으므로 그 뒤로 집계가 바뀌지 않는다. */
    void collect(List<StompConnection> connections) throws InterruptedException {
        long end = System.nanoTime() + collect * SECOND;
        deadline = end;
        LoadRun.waitUntil(end + 1);
        connections.forEach(StompConnection::finishReceiving);
    }

    /**
     * 워밍업이 제대로 끝나지 않은 이유. 끝났으면 null이다. 모든 메시지가 구독자 모두에게 한 번씩 왔고, 계측하면({@code traced}가 null이 아니면)
     * 서버의 처리 기록도 보낸 수만큼 남았어야 끝난 것이다.
     */
    String warmupProblem(Callable<Long> traced, long limitMillis) throws Exception {
        long end = System.nanoTime() + limitMillis * 1_000_000;
        long expected = (long) RATE * warmup;
        while (true) {
            Tally tally = warmed.tally();
            boolean delivered = tally.missing() == 0;
            long processed = delivered && traced != null ? traced.call() : expected;
            boolean waiting = !delivered || processed != expected;
            if (failures.isEmpty() && waiting && System.nanoTime() - end < 0) {
                Thread.sleep(20);
                continue;
            }
            if (failures.isEmpty() && !waiting && tally.duplicated() == 0 && tally.unexpected() == 0) {
                return null;
            }
            return "전달 누락 " + tally.missing() + "건, 전달 중복 " + tally.duplicated() + "건, 다른 방송 구독자에게 전달 "
                    + tally.unexpected() + "건, 서버 처리 기록 " + (delivered && traced != null ? processed + "건" : "확인 안 함")
                    + "(전송 " + expected + "건), 오류 " + failures.stream().distinct().toList();
        }
    }

    private UUID[] send(LoadSession session, long[] broadcasts, List<SendSchedule.Send> schedule, boolean warm)
            throws InterruptedException {
        UUID[] ids = new UUID[schedule.size()];
        long start = System.nanoTime() + SECOND / 5;
        for (int i = 0; i < schedule.size(); i++) {
            int message = i;
            ids[i] = UUID.randomUUID();
            String body = LoadRun.body(ids[i], (warm ? "[w-" : "[m-") + i + "]");
            LoadRun.waitUntil(start + schedule.get(i).offsetNanos());
            session.connections.get(schedule.get(i).sender()).chat(broadcasts[SendPlan.target(shape, i, BROADCASTS)],
                    body, nanos -> {
                        if (!warm) {
                            sentAt.set(message, nanos);
                        }
                    });
        }
        return ids;
    }

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        if (closed(nanos)) {
            return;
        }
        int content = LoadRun.indexOf(frame, LoadRun.CONTENT, 0);
        if (content < 0) {
            failures.add(frame.toString().lines().reduce((head, last) -> last).orElse("")
                    .replaceAll("\"clientMessageId\":\"[^\"]*\"", ""));
            return;
        }
        int marker = content + LoadRun.CONTENT.length();
        int message = (int) LoadRun.number(frame, marker + "[m-".length());
        if (frame.charAt(marker + 1) == 'w') {
            warmed.add(message, connection.index);
            return;
        }
        measured.add(message, connection.index);
        latencies.add((nanos - sentAt.get(message)) / 1_000);
    }

    @Override
    public void failure(StompConnection connection, boolean disconnected, String detail) {
        if (!closed(System.nanoTime())) {
            failures.add((disconnected ? "끊김 " : "ERROR ") + detail);
        }
    }

    private boolean closed(long nanos) {
        Long end = deadline;
        return end != null && nanos - end > 0;
    }

    private static Map<UUID, Integer> stored(LoadEnvironment environment) throws Exception {
        Map<UUID, Integer> rows = new java.util.HashMap<>();
        try (Connection db = environment.connect(); Statement sql = db.createStatement();
                ResultSet row = sql.executeQuery("SELECT client_message_id FROM chat_messages WHERE content LIKE '[m-%'")) {
            while (row.next()) {
                rows.merge(row.getObject(1, UUID.class), 1, Integer::sum);
            }
        }
        return rows;
    }

    private void judge(Report report, LoadSession session, UUID[] ids, Map<UUID, Integer> stored) {
        int missingRows = 0;
        for (int m = 0; m < ids.length; m++) {
            missingRows += stored.containsKey(ids[m]) ? 0 : 1;
        }
        Tally tally = measured.tally();
        List<SendSchedule.Send> actual = new ArrayList<>();
        int[] perSender = new int[CONNECTIONS];
        for (int m = 0; m < ids.length; m++) {
            if (sentAt.get(m) != 0) {
                actual.add(new SendSchedule.Send(sentAt.get(m), m % CONNECTIONS));
                perSender[m % CONNECTIONS]++;
            }
        }
        long first = actual.stream().mapToLong(SendSchedule.Send::offsetNanos).min().orElse(0);
        long last = actual.stream().mapToLong(SendSchedule.Send::offsetNanos).max().orElse(0);
        report.add("connections_open", session.connections.stream().filter(StompConnection::isOpen).count());
        report.add("sends", actual.size());
        report.add("sends_per_second", actual.size() / Math.max(1e-9, (last - first) / 1e9));
        report.add("sends_per_sender_min", IntStream.of(perSender).min().orElse(0));
        report.add("sends_per_sender_max", IntStream.of(perSender).max().orElse(0));
        report.add("sender_busiest_1s", SendPlan.busiestWindow(actual, SECOND));
        report.add("sender_busiest_10s", SendPlan.busiestWindow(actual, 10 * SECOND));
        report.add("receipts", latencies.size());
        report.add("receipts_per_message", latencies.size() / (double) ids.length);
        report.percentiles("receive", List.copyOf(latencies));
        report.require(actual.size() == ids.length, "시작하지 못한 전송 " + (ids.length - actual.size()) + "건");
        report.require(actual.size() / Math.max(1e-9, (last - first) / 1e9) >= RATE * 0.99, "처리량이 목표의 99% 미만");
        report.require(missingRows == 0, "저장 누락 " + missingRows + "건");
        report.require(stored.values().stream().allMatch(count -> count == 1), "저장 중복");
        report.require(tally.missing() == 0, "전달 누락 " + tally.missing() + "건");
        report.require(tally.duplicated() == 0, "전달 중복 " + tally.duplicated() + "건");
        report.require(tally.unexpected() == 0, "다른 방송 구독자에게 전달 " + tally.unexpected() + "건");
        failures.stream().collect(Collectors.groupingBy(f -> f, TreeMap::new, Collectors.counting()))
                .forEach((detail, count) -> report.problems().add(count + "건 " + detail));
    }

    private void resources(Report report, LoadSession session, long wallStart, long postgresMicros) {
        LoadRun.Usage server = LoadRun.Usage.of(session.server.command("samples"), wallStart, measure);
        report.add("server_cpu_cores", server.cores());
        report.add("server_inbound_queue_max", server.inboundMax());
        report.add("pc_cpu_max_percent", server.pcCpuMax());
        report.add("postgres_cpu_cores", postgresMicros / 1e6 / (measure + collect));
        String[] lock = session.server.command("lock").split(" ");
        report.add("lock_call_p95_ms", Long.parseLong(lock[2]) / 1e6);
    }

    /** 서버 단계별 시간. {@code lock_wait_estimate}는 추정이고({@link SendTrace#lockWaitEstimates}) 나머지는 DB 왕복이 든 실측이다. */
    static void steps(Report report, List<Row> rows) {
        Map<String, ToLongFunction<Row>> steps = new java.util.LinkedHashMap<>();
        steps.put("server_total", Row::totalMicros);
        steps.put("connection_wait", Row::connectionMicros);
        steps.put("transaction", Row::transactionMicros);
        steps.put("first_lock_call", Row::firstLockMicros);
        steps.put("failed_lock_call", Row::failedLockMicros);
        steps.put("relock_call", Row::relockMicros);
        steps.put("lock_held", Row::lockHeldMicros);
        steps.put("idempotency", Row::idempotencyMicros);
        steps.put("broadcast_status", Row::broadcastMicros);
        steps.put("insert", Row::insertMicros);
        steps.put("commit", Row::commitMicros);
        steps.put("nickname", Row::nicknameMicros);
        steps.forEach((name, step) -> report.percentiles(name, rows.stream().map(step::applyAsLong).toList()));
        report.percentiles("lock_wait_estimate", SendTrace.lockWaitEstimates(rows));
        rows.stream().collect(Collectors.groupingBy(Row::result, TreeMap::new, Collectors.counting()))
                .forEach((result, count) -> report.add("result_" + result, count));
        rows.stream().collect(Collectors.groupingBy(row -> row.result() + "_" + row.statements(), TreeMap::new,
                Collectors.counting())).forEach((key, count) -> report.add("sql_count_" + key, count));
    }
}
