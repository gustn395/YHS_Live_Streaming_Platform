package chatload;

import chatload.RunJudge.Facts;
import chatload.RunJudge.Verdict;
import chatload.SendSchedule.Send;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 부하 측정 한 번(CH-D057~CH-D059). 연결 → 워밍업 → 본 측정 → 수집 → DB 대조 → 판정 순서다. 전달마다 하는 일은 수신 기록 1바이트, 지연
 * 히스토그램, 초 단위 카운터뿐이고 로그와 파일은 측정이 끝난 뒤에 쓴다.
 */
final class LoadRun implements StompConnection.Listener {

    /** 측정 조건. 시간은 초다. */
    record Spec(int connections, int rate, int cacheLimit, int warmup, int measure, int collect) {

        String name() {
            return connections + "x" + rate + "-cache" + cacheLimit;
        }

        static Spec parse(String run, int warmup, int measure, int collect) {
            Matcher parts = Pattern.compile("([1-9]\\d{0,5})x([1-9]\\d{0,5})@(\\d{1,9})").matcher(run);
            if (!parts.matches()) {
                throw new IllegalArgumentException("'연결 수x초당 메시지@조회 캐시 한도'가 아니다: " + run);
            }
            return new Spec(Integer.parseInt(parts.group(1)), Integer.parseInt(parts.group(2)),
                    Integer.parseInt(parts.group(3)), warmup, measure, collect);
        }

        /** 토큰이 유효해야 하는 시간: 워밍업부터 마지막 SEND까지의 최대 시간에 구간 사이의 자원 조회 몫 10초를 더했다. */
        long secondsWithTokens() {
            return 10L + warmup + collect + measure;
        }

        /** 돌아가며 보내는 로그인 연결 수. */
        int senders() {
            return Math.min(MEMBERS, connections);
        }
    }

    static final String SUMMARY_HEADER = "run,connections,rate,cacheLimit,result,targetReached,latencyMet,sends,"
            + "sendsPerSec,deliveriesInWindow,deliveriesPerSec,expectedAll,expectedStored,received,storageMissing,"
            + "storageDuplicates,deliveryMissing,deliveryDuplicates,deliveredWithoutRow,identityMismatches,disconnects,"
            + "errors,warmupDisconnects,warmupErrors,p50Ms,p95Ms,p99Ms,maxMs,latencyOverflow,lockCalls,lockP50Ms,"
            + "lockP95Ms,lockP99Ms,lockMaxMs,serverCpuCores,serverHeapMaxMb,serverGcMs,serverInboundQueueMax,"
            + "serverOutboundQueueMax,toolCpuCores,toolHeapMaxMb,toolGcMs,sendLateP99Ms,sendLateMaxMs,postgresCpuCores,"
            + "redisCpuCores,pcCpuMaxPercent,"
            + "sendsNotStartedInWindow,receivedAfterDeadline,warmupUndeliveredAtStart,unidentifiedErrors,"
            + "serverInboundActiveMax,serverOutboundActiveMax";

    static final int MEMBERS = 100;
    static final int WARMUP_MESSAGE = -1;
    private static final long WARMUP_SEED = 1;
    private static final long MEASURE_SEED = 2;
    private static final long SECOND = 1_000_000_000L;
    static final String CONTENT = "\"content\":\"";
    private static final String MESSAGE_ID = "\"messageId\":";
    private static final String PADDING = " 부하 측정용 채팅 메시지입니다. 평범한 길이로 씁니다.";

    private static final Pattern CLIENT_MESSAGE_ID = Pattern.compile("\"clientMessageId\":\"([0-9a-fA-F-]{36})\"");

    private enum Phase { WARMUP, MEASURE, AFTER_DEADLINE, OUTSIDE_WINDOW, UNIDENTIFIED }

    private final Spec spec;
    private final int messages;
    /** 보낸 식별자 → 본 측정 메시지 번호. 워밍업 메시지는 {@link #WARMUP_MESSAGE}다. */
    private final Map<UUID, Integer> sent = new ConcurrentHashMap<>();
    private final AtomicLongArray sentAt;
    /** 메시지마다 처음 받은 messageId. 다른 ID로 또 오면 불일치로 센다. */
    private final AtomicLongArray deliveredId;
    private final DeliveryLedger ledger;
    private final LatencyHistogram latency = new LatencyHistogram();
    private final LatencyHistogram lateness = new LatencyHistogram();
    private final AtomicLongArray sendsPerSecond;
    private final AtomicLongArray deliveriesPerSecond;
    private final LongAdder identityMismatches = new LongAdder();
    private final LongAdder afterDeadline = new LongAdder();
    private final LongAdder warmupDeliveries = new LongAdder();
    private long warmupDeliveredAtStart;
    private final AtomicInteger warmupDisconnects = new AtomicInteger();
    private final AtomicInteger disconnects = new AtomicInteger();
    private final AtomicInteger warmupErrors = new AtomicInteger();
    private final AtomicInteger errors = new AtomicInteger();
    private final AtomicInteger unidentifiedErrors = new AtomicInteger();
    private final Map<String, Integer> failures = new ConcurrentHashMap<>();
    private volatile Phase phase = Phase.WARMUP;
    private volatile long measureStart;
    private volatile long windowEnd;
    private volatile long deadline;

    LoadRun(Spec spec) {
        this.spec = spec;
        messages = spec.rate() * spec.measure();
        sentAt = new AtomicLongArray(messages);
        deliveredId = new AtomicLongArray(messages);
        ledger = new DeliveryLedger(spec.connections(), messages);
        sendsPerSecond = new AtomicLongArray(spec.measure() + spec.collect() + 1);
        deliveriesPerSecond = new AtomicLongArray(spec.measure() + spec.collect() + 1);
    }

    /** 측정하고 {@link #SUMMARY_HEADER} 순서의 한 줄을 돌려준다. 자세한 기록은 {@code directory}에 쓴다. */
    String execute(LoadEnvironment environment, Path directory) throws Exception {
        Files.createDirectories(directory);
        try (LoadSession session = new LoadSession(environment, spec.cacheLimit(), MEMBERS,
                directory.resolve("server.log"));
                ResourceSampler tool = new ResourceSampler().start()) {
            long broadcast = session.broadcast();
            String topic = "/topic/chat/" + broadcast;
            session.open(spec.connections(), this, connection -> {
                if (connection.index < MEMBERS) {
                    connection.subscribe("e", "/user/queue/errors");
                }
                connection.subscribeConfirmed("t", topic);
            });
            LoadSession.requireTokens(session.tokensExpireAt(), Instant.now(), spec.secondsWithTokens());
            warmUp(session, broadcast);

            session.server.command("lock-reset");
            long postgresBefore = environment.postgresCpuMicros();
            long redisBefore = environment.redisCpuMicros();
            int connectedAtStart = (int) session.connections.stream().filter(StompConnection::isOpen).count();
            long wallStart = measure(session, broadcast);
            long postgresCpu = environment.postgresCpuMicros() - postgresBefore;
            long redisCpu = environment.redisCpuMicros() - redisBefore;
            finishCollecting(session.connections);

            String[] lock = session.server.command("lock").split(" ");
            String serverSamples = session.server.command("samples");
            String toolSamples = tool.csv();
            int[] storedRows = verifyStorage(environment, broadcast);
            Outcome outcome = judge(storedRows, connectedAtStart);
            writeDetails(directory, serverSamples, toolSamples, wallStart, session.server.command("counters"));
            return summary(outcome, lock, Usage.of(serverSamples, wallStart, spec.measure()),
                    Usage.of(toolSamples, wallStart, spec.measure()), postgresCpu, redisCpu);
        }
    }

    /** 판정과 그 판정에 쓴 값. 한 번 읽어 고정하고 요약 CSV도 이 값만 쓴다. */
    record Outcome(Verdict verdict, long deliveriesInWindow, long identityMismatches, int disconnects, int errors,
                   int unidentifiedErrors, int warmupDisconnects, int warmupErrors, long p50Nanos, long p95Nanos, long p99Nanos, long maxNanos,
                   long latencyOverflow) {
    }

    /**
     * {@link #finishCollecting} 뒤에 부른다. 마감 뒤에 온 수신·오류는 기록에 들어가지 않으므로 값이 더 바뀌지 않는다.
     */
    Outcome judge(int[] storedRows, int connectedAtStart) {
        boolean[] targets = new boolean[messages];
        for (int i = 0; i < messages; i++) {
            targets[i] = isTarget(i);
        }
        long deliveries = window(deliveriesPerSecond);
        long mismatches = identityMismatches.sum();
        int lost = disconnects.get();
        int failed = errors.get();
        int unidentified = unidentifiedErrors.get();
        int warmupLost = warmupDisconnects.get();
        long p95 = latency.percentileNanos(95);
        long p99 = latency.percentileNanos(99);
        Verdict verdict = RunJudge.judge(new Facts(spec.connections(), spec.rate(), spec.measure(), targets, storedRows,
                ledger, deliveries, connectedAtStart, warmupLost, lost, failed,
                unidentified, mismatches, p95, p99));
        return new Outcome(verdict, deliveries, mismatches, lost, failed, unidentified, warmupLost,
                warmupErrors.get(), latency.percentileNanos(50), p95, p99, latency.maxNanos(), latency.overflowCount());
    }

    // ---- 전송 ----

    private void warmUp(LoadSession session, long broadcast) throws InterruptedException {
        long start = System.nanoTime() + SECOND;
        for (Send send : SendSchedule.create(spec.rate(), spec.warmup(), spec.senders(), WARMUP_SEED)) {
            waitUntil(start + send.offsetNanos());
            UUID id = UUID.randomUUID();
            sent(id, WARMUP_MESSAGE);
            session.connections.get(send.sender()).chat(broadcast, body(id, "[w]"), nanos -> { });
        }
        waitUntil(start + spec.warmup() * SECOND);
        // 워밍업의 서버 처리가 본 측정에 섞이지 않게 전달이 끝나기를 기다린다. 밀린 서버는 수집 시간까지만
        // 기다린다. 요약의 warmupUndeliveredAtStart가 0이 아니면 본 측정과 잠금 통계에 워밍업의 처리가 섞여 있다
        long limit = System.nanoTime() + spec.collect() * SECOND;
        while (warmupDeliveries.sum() < warmupExpected() && System.nanoTime() - limit < 0) {
            Thread.sleep(5);
        }
        warmupDeliveredAtStart = warmupDeliveries.sum();
    }

    private long warmupExpected() {
        return (long) spec.rate() * spec.warmup() * spec.connections();
    }

    /** 일정대로 보내고 본 측정 구간이 끝날 때 돌아온다. 시작 시각(벽시계 ms)을 돌려준다. */
    private long measure(LoadSession session, long broadcast) throws InterruptedException {
        List<Send> schedule = SendSchedule.create(spec.rate(), spec.measure(), spec.senders(), MEASURE_SEED);
        begin(System.nanoTime() + SECOND / 5);
        long wallStart = System.currentTimeMillis() + 200;
        for (int i = 0; i < schedule.size(); i++) {
            Send send = schedule.get(i);
            UUID id = UUID.randomUUID();
            sent(id, i);
            String body = body(id, "[m-" + i + "]");
            long due = measureStart + send.offsetNanos();
            waitUntil(due);
            int message = i;
            session.connections.get(send.sender()).chat(broadcast, body, nanos -> started(message, due, nanos));
        }
        waitUntil(windowEnd);
        return wallStart;
    }

    /** 수집 마감까지 기다리고, 마감 전에 온 수신의 처리가 모두 끝나면 돌아온다. 이 뒤의 수신은 마감 뒤의 것이라 판정을 바꾸지 않는다. */
    void finishCollecting(List<StompConnection> connections) throws InterruptedException {
        waitUntil(deadline + 1);
        connections.forEach(StompConnection::finishReceiving);
    }

    void begin(long start) {
        measureStart = start;
        windowEnd = start + spec.measure() * SECOND;
        deadline = windowEnd + spec.collect() * SECOND;
        phase = Phase.MEASURE;
    }

    /** 본 측정 구간 안에 전송을 실제로 시작한 메시지만 대상이다(CH-D058 (2)). 처리량·저장·전달·지연이 모두 이 집합을 쓴다. */
    private boolean isTarget(int message) {
        long started = sentAt.get(message);
        return started != 0 && started - windowEnd < 0;
    }

    /** 보내기 전에 적어 둔다. 개인 오류가 오면 어느 메시지의 오류인지 여기서 찾는다. */
    void sent(UUID id, int message) {
        sent.put(id, message);
    }

    /** 연결이 이 메시지를 실제로 보내기 시작했다. */
    void started(int message, long due, long nanos) {
        sentAt.set(message, nanos);
        lateness.record(nanos - due);
        sendsPerSecond.incrementAndGet(second(nanos));
    }

    static String body(UUID id, String marker) {
        return "{\"clientMessageId\":\"" + id + "\",\"content\":\"" + marker + PADDING + "\"}";
    }

    /**
     * 예정 시각까지 기다린다. 마지막 20ms는 1ms씩 나눠 자고 2ms부터는 잠들지 않는다. Windows에서 {@code parkNanos}는 약 15ms 단위로만
     * 깨지만 {@code Thread.sleep(1)}은 더 정밀한 타이머를 쓴다.
     */
    static void waitUntil(long nanos) throws InterruptedException {
        for (long left = nanos - System.nanoTime(); left > 0; left = nanos - System.nanoTime()) {
            if (left > 20_000_000) {
                TimeUnit.NANOSECONDS.sleep(left - 18_000_000);
            } else if (left > 2_000_000) {
                Thread.sleep(1);
            } else {
                Thread.onSpinWait();
            }
        }
    }

    // ---- 수신 ----

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        int content = indexOf(frame, CONTENT, 0);
        if (content < 0) { // 개인 오류 큐
            String error = frame.toString().lines().reduce((head, last) -> last).orElse("");
            failure(false, CLIENT_MESSAGE_ID.matcher(error).replaceAll(""), phaseOf(error, nanos));
            return;
        }
        int marker = content + CONTENT.length();
        if (frame.charAt(marker + 1) == 'w') {
            warmupDeliveries.increment();
            return;
        }
        int message = (int) number(frame, marker + "[m-".length());
        if (nanos - deadline > 0) {
            afterDeadline.increment();
            return;
        }
        if (!isTarget(message)) {
            return;
        }
        long messageId = number(frame, indexOf(frame, MESSAGE_ID, 0) + MESSAGE_ID.length());
        if (!deliveredId.compareAndSet(message, 0, messageId) && deliveredId.get(message) != messageId) {
            identityMismatches.increment();
        }
        ledger.received(connection.index, message);
        latency.record(nanos - sentAt.get(message));
        deliveriesPerSecond.incrementAndGet(second(nanos));
    }

    @Override
    public void failure(StompConnection connection, boolean disconnected, String detail) {
        failure(disconnected, detail, phaseAt(System.nanoTime()));
    }

    private Phase phaseAt(long nanos) {
        return phase == Phase.MEASURE && nanos - deadline > 0 ? Phase.AFTER_DEADLINE : phase;
    }

    /** 개인 오류는 그 SEND의 구간에 넣는다. 본 측정 중에 왔는데 보낸 메시지를 찾을 수 없으면 식별 불가로 따로 센다. */
    private Phase phaseOf(String error, long nanos) {
        Phase arrived = phaseAt(nanos);
        if (arrived != Phase.MEASURE) {
            return arrived;
        }
        Matcher id = CLIENT_MESSAGE_ID.matcher(error);
        Integer message = id.find() ? sent.get(UUID.fromString(id.group(1))) : null;
        if (message == null) {
            return Phase.UNIDENTIFIED;
        }
        if (message == WARMUP_MESSAGE) {
            return Phase.WARMUP;
        }
        return isTarget(message) ? Phase.MEASURE : Phase.OUTSIDE_WINDOW;
    }

    private void failure(boolean disconnected, String detail, Phase of) {
        failures.merge(of + " " + detail, 1, Integer::sum);
        if (of == Phase.MEASURE) {
            (disconnected ? disconnects : errors).incrementAndGet();
        } else if (of == Phase.WARMUP) {
            (disconnected ? warmupDisconnects : warmupErrors).incrementAndGet();
        } else if (of == Phase.UNIDENTIFIED) {
            unidentifiedErrors.incrementAndGet();
        }
    }

    private int second(long nanos) {
        return (int) Math.min((nanos - measureStart) / SECOND, sendsPerSecond.length() - 1);
    }

    private long window(AtomicLongArray perSecond) {
        long total = 0;
        for (int i = 0; i < spec.measure(); i++) {
            total += perSecond.get(i);
        }
        return total;
    }

    static int indexOf(CharSequence text, String wanted, int from) {
        int last = text.length() - wanted.length();
        for (int i = from; i <= last; i++) {
            int matched = 0;
            while (matched < wanted.length() && text.charAt(i + matched) == wanted.charAt(matched)) {
                matched++;
            }
            if (matched == wanted.length()) {
                return i;
            }
        }
        return -1;
    }

    static long number(CharSequence text, int from) {
        long value = 0;
        for (int i = from; text.charAt(i) >= '0' && text.charAt(i) <= '9'; i++) {
            value = value * 10 + text.charAt(i) - '0';
        }
        return value;
    }

    // ---- 저장 대조 ----

    /** 예정한 SEND마다 DB 행 수를 센다. 전달된 messageId가 DB와 다르거나, 보낸 적 없는 식별자의 행이 있으면 불일치로 센다. */
    private int[] verifyStorage(LoadEnvironment environment, long broadcast) throws Exception {
        int[] rows = new int[messages];
        try (Connection db = environment.connect(); PreparedStatement sql = db.prepareStatement("SELECT id, "
                + "client_message_id, content FROM chat_messages WHERE broadcast_id = ? AND content LIKE '[m-%'")) {
            sql.setLong(1, broadcast);
            try (ResultSet row = sql.executeQuery()) {
                while (row.next()) {
                    Integer message = sent.get(row.getObject(2, UUID.class));
                    if (message == null || !row.getString(3).startsWith("[m-" + message + "]")) {
                        identityMismatches.increment();
                        continue;
                    }
                    rows[message]++;
                    long delivered = deliveredId.get(message);
                    if (delivered != 0 && delivered != row.getLong(1)) {
                        identityMismatches.increment();
                    }
                }
            }
        }
        return rows;
    }

    // ---- 기록 ----

    /** 본 측정 구간의 자원 사용(1초 표본). 표본이 모자라면 자원 값만 측정 불가(NaN·-1)이고 부하 판정은 그대로다. */
    record Usage(double cores, long heapMaxMb, long gcMillis, long inboundMax, long outboundMax, long pcCpuMax,
                 long inboundActiveMax, long outboundActiveMax) {

        static final Usage UNAVAILABLE = new Usage(Double.NaN, -1, -1, -1, -1, -1, -1, -1);

        static Usage of(String samples, long wallStart, int seconds) {
            long[][] in = Arrays.stream(samples.split(" ")).filter(sample -> !sample.isEmpty())
                    .map(sample -> Arrays.stream(sample.split(",")).mapToLong(Long::parseLong).toArray())
                    .filter(v -> v[0] >= wallStart && v[0] <= wallStart + seconds * 1_000L).toArray(long[][]::new);
            if (in.length < 2 || in[in.length - 1][0] <= in[0][0]) {
                return UNAVAILABLE;
            }
            long[] first = in[0];
            long[] last = in[in.length - 1];
            return new Usage((double) (last[1] - first[1]) / (last[0] - first[0]), max(in, 2), last[4] - first[4],
                    max(in, 5), max(in, 6), max(in, 7), max(in, 8), max(in, 9));
        }

        private static long max(long[][] samples, int column) {
            return Arrays.stream(samples).mapToLong(v -> v[column]).max().orElseThrow();
        }
    }

    private String summary(Outcome o, String[] lock, Usage server, Usage tool, long postgresCpu, long redisCpu) {
        Verdict v = o.verdict();
        double seconds = spec.measure();
        Object[] values = {spec.name(), spec.connections(), spec.rate(), spec.cacheLimit(), v.result(),
                v.targetReached(), v.latencyMet(), v.sends(), v.sends() / seconds,
                o.deliveriesInWindow(), o.deliveriesInWindow() / seconds, v.expectedAll(), v.expectedStored(),
                v.received(), v.storageMissing(), v.storageDuplicates(), v.deliveryMissing(), v.deliveryDuplicates(),
                v.deliveredWithoutRow(), o.identityMismatches(), o.disconnects(), o.errors(),
                o.warmupDisconnects(), o.warmupErrors(), millis(o.p50Nanos()), millis(o.p95Nanos()),
                millis(o.p99Nanos()), millis(o.maxNanos()), o.latencyOverflow(), lock[0], millis(Long.parseLong(lock[1])), millis(Long.parseLong(lock[2])),
                millis(Long.parseLong(lock[3])), millis(Long.parseLong(lock[4])), server.cores(), server.heapMaxMb(),
                server.gcMillis(), server.inboundMax(), server.outboundMax(), tool.cores(), tool.heapMaxMb(),
                tool.gcMillis(), millis(lateness.percentileNanos(99)), millis(lateness.maxNanos()),
                postgresCpu / 1e6 / seconds, redisCpu / 1e6 / seconds, Math.max(server.pcCpuMax(), tool.pcCpuMax()),
                v.notStarted(), afterDeadline.sum(), warmupExpected() - warmupDeliveredAtStart,
                o.unidentifiedErrors(), server.inboundActiveMax(), server.outboundActiveMax()};
        StringBuilder line = new StringBuilder();
        for (Object value : values) {
            line.append(line.isEmpty() ? "" : ",")
                    .append(value instanceof Double number ? String.format(Locale.ROOT, "%.2f", number) : value);
        }
        return line.toString();
    }

    static double millis(long nanos) {
        return nanos / 1e6;
    }

    private void writeDetails(Path directory, String serverSamples, String toolSamples, long wallStart,
                              String counters)
            throws IOException {
        StringBuilder perSecond = new StringBuilder("second,sends,deliveries\n");
        for (int i = 0; i < sendsPerSecond.length(); i++) {
            perSecond.append(i).append(',').append(sendsPerSecond.get(i)).append(',').append(deliveriesPerSecond.get(i))
                    .append('\n');
        }
        Files.writeString(directory.resolve("per-second.csv"), perSecond);
        Files.writeString(directory.resolve("server-resources.csv"),
                ResourceSampler.HEADER + "\n" + serverSamples.replace(' ', '\n') + "\n");
        Files.writeString(directory.resolve("tool-resources.csv"),
                ResourceSampler.HEADER + "\n" + toolSamples.replace(' ', '\n') + "\n");
        StringBuilder notes = new StringBuilder(spec + "\nmeasure epochMs " + wallStart + "~"
                + (wallStart + spec.measure() * 1_000L) + "\nwarmup deliveries at measure start "
                + warmupDeliveredAtStart + "/" + warmupExpected() + "\nserver counters since startup: " + counters + "\n");
        failures.forEach((detail, count) -> notes.append(count).append(" x ").append(detail).append('\n'));
        Files.writeString(directory.resolve("notes.txt"), notes);
    }
}
