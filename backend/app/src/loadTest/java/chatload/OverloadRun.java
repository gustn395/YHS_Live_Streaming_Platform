package chatload;

import chatload.LoadRun.Spec;
import chatload.LoadRun.Usage;
import chatload.OverloadJudge.Client;
import chatload.OverloadJudge.Messages;
import chatload.OverloadJudge.Recovery;
import chatload.OverloadJudge.Server;
import chatload.OverloadJudge.Verdict;
import chatload.SendSchedule.Send;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 과부하 측정 한 번(CH-D065). 연결 → 낮은 부하의 워밍업 → 과부하 → 서버가 밀린 일을 끝낼 때까지 대기 → 끊긴 연결의 재연결·복구 → 정상 전송 확인 → 판정.
 * 기준 부하({@link LoadRun})와 달리 처리량과 지연은 기록만 하고, 정책에 따른 거부·종료를 그 밖의 실패와 나눈다.
 *
 * <p>SEND의 약 5%는 이미 저장된 메시지의 재전송이다({@link RetryPlan}). 재전송의 거부는 첫 전송의 거부와 따로 세고, 성공한 재전송은 서버가 답하지
 * 않으므로(CH-D023) "거부되지 않은 수"로만 적는다.
 */
final class OverloadRun implements StompConnection.Listener {

    static final String SUMMARY_HEADER = "order,run,connections,rate,result,reasons,totalSends,newSends,retrySends,"
            + "newStored,newRejected,newUnknownWithSender,retryRejected,retryNotRejected,notSentSenderClosed,"
            + "notStarted,expectedDeliveries,received,missingOnKept,missingOnClosed,duplicates,limitDisconnects,bufferCloses,"
            + "timeCloses,otherDisconnects,otherErrors,p50Ms,p95Ms,p99Ms,maxMs,latencyOverflow,"
            + "triggeredRejection,triggeredDirectDelivery,triggeredLimitClose,serverOverloadRejections,lockTimeouts,"
            + "directDeliveries,serverInboundQueueMax,serverOutboundQueueMax,serverInboundActiveMax,"
            + "serverOutboundActiveMax,serverCpuCores,serverHeapMaxMb,serverGcMs,toolCpuCores,toolGcMs,pcCpuMaxPercent,"
            + "sendLateMaxMs,drainSeconds,threadDumps,threadDumpAttempts,threadDumpMs,reconnected,recoveryMissing,"
            + "storedNotInAfterQuery";

    /** 워밍업은 보호 장치가 발동하지 않는 부하로 한다. 워밍업에서 연결이 끊기면 본 측정 조건이 깨진다. */
    private static final int WARMUP_RATE = 20;
    private static final int RECOVERY_MESSAGES = 20;
    private static final int DRAIN_LIMIT_SECONDS = 60;
    private static final int RECOVERY_WAIT_SECONDS = 15;
    /** 토큰이 남아 있어야 하는 회복 시간의 여유(정상 전송 시간 제외): 수신 안정 30초, 재연결 60초, 전송 제한 대기 11초, 수신 대기. */
    private static final int RECOVERY_SECONDS = 30 + 60 + 11 + RECOVERY_WAIT_SECONDS;
    /** 정상 전송에서 한 회원이 다음 메시지를 보내기까지의 최소 간격. 전송 제한(CH-D025, 1초 2건·10초 10건)보다 여유를 둔다. */
    private static final long MEMBER_GAP_NANOS = 1_200_000_000L;
    /** 재연결이 이만큼 실패하면 서버가 회복하지 못한 것으로 보고 더 시도하지 않는다. */
    private static final int RECONNECT_FAILURE_LIMIT = 5;
    private static final long WARMUP_SEED = 1;
    private static final long MEASURE_SEED = 2;
    private static final long SECOND = 1_000_000_000L;
    private static final int WARMUP_MESSAGE = -1;
    private static final int RECOVERY_MESSAGE = -2;
    private static final String BUSY = "CHAT_SEND_BUSY";
    private static final String MESSAGE_ID = "\"messageId\":";
    private static final Pattern MESSAGE_IDS = Pattern.compile("\"messageId\":(\\d+)");
    private static final Pattern CLIENT_MESSAGE_ID = Pattern.compile("\"clientMessageId\":\"([0-9a-fA-F-]{36})\"");
    private static final Pattern CODE = Pattern.compile("\"code\":\"([A-Z_]+)\"");

    private enum Phase { WARMUP, OVERLOAD, RECOVERY }

    private final Spec spec;
    private final int slots;
    private final int senders;
    private final Map<UUID, Integer> sent = new ConcurrentHashMap<>();
    private final UUID[] ids;
    /** 자리마다 실제로 보내기 시작한 시각. 재전송 자리도 들어간다. */
    private final AtomicLongArray startedAt;
    /** 그 자리가 새 메시지를 보냈다(1). 재전송 자리와 건너뛴 자리는 0이다. */
    private final AtomicIntegerArray fresh;
    private final AtomicIntegerArray rejected;
    /** 새 메시지마다 그것을 다시 보낸 자리에 1을 더한 값. 다시 보내지 않았으면 0이다. */
    private final AtomicIntegerArray retried;
    private final AtomicLongArray deliveredId;
    private final DeliveryLedger ledger;
    private final DeliveryLedger recoveryLedger;
    private final AtomicIntegerArray disconnected;
    private final LatencyHistogram latency = new LatencyHistogram();
    private final LatencyHistogram lateness = new LatencyHistogram();
    private final LongAdder warmupDeliveries = new LongAdder();
    private final LongAdder warmupFailures = new LongAdder();
    private final LongAdder busyNew = new LongAdder();
    private final LongAdder busyRetry = new LongAdder();
    private final LongAdder otherErrors = new LongAdder();
    private final LongAdder unidentifiedErrors = new LongAdder();
    private final LongAdder identityMismatches = new LongAdder();
    private final LongAdder recoveryErrors = new LongAdder();
    private final Map<String, Integer> failures = new ConcurrentHashMap<>();
    /** 복구 단계에서 끊긴 연결. 재연결 명단에 넣은 연결은 빼고 복구 실패로 센다. */
    private final Set<StompConnection> recoveryCloses = ConcurrentHashMap.newKeySet();
    /** 재연결 명단을 만들 때 닫혀 있던 연결. 이 연결들의 늦은 종료 알림은 다시 세지 않는다. */
    private final Set<StompConnection> handedOver = ConcurrentHashMap.newKeySet();
    /** 근거를 확정한 때의 {@link #startedAt}. 확정하기 전에는 null이다. */
    private volatile long[] fixedStarts;
    private int skipped;
    private long warmupUndelivered;
    private volatile Phase phase = Phase.WARMUP;

    OverloadRun(Spec spec) {
        this.spec = spec;
        slots = spec.rate() * spec.measure();
        senders = spec.senders();
        ids = new UUID[slots];
        startedAt = new AtomicLongArray(slots);
        fresh = new AtomicIntegerArray(slots);
        rejected = new AtomicIntegerArray(slots);
        retried = new AtomicIntegerArray(slots);
        deliveredId = new AtomicLongArray(slots);
        ledger = new DeliveryLedger(spec.connections(), slots);
        recoveryLedger = new DeliveryLedger(spec.connections(), RECOVERY_MESSAGES);
        disconnected = new AtomicIntegerArray(spec.connections());
    }

    /** 측정하고 {@link #SUMMARY_HEADER}에서 order를 뺀 한 줄을 돌려준다. */
    String execute(LoadEnvironment environment, Path directory, String... serverOptions) throws Exception {
        Files.createDirectories(directory);
        Path serverLog = directory.resolve("server.log");
        try (LoadSession session = new LoadSession(environment, spec.cacheLimit(), LoadRun.MEMBERS, serverLog,
                serverOptions); ResourceSampler tool = new ResourceSampler().start()) {
            long broadcast = session.broadcast();
            session.open(spec.connections(), this, connection -> subscribe(connection, broadcast));
            LoadSession.requireTokens(session.tokensExpireAt(), java.time.Instant.now(),
                    spec.secondsWithTokens() + DRAIN_LIMIT_SECONDS + RECOVERY_SECONDS
                            + RECOVERY_MESSAGES * recoveryIntervalNanos(senders) / SECOND + 1);
            warmUp(session, broadcast);
            Map<String, Long> before = counters(session);
            long wallStart = System.currentTimeMillis();
            try {
                return overload(environment, session, tool, broadcast, before, wallStart, directory, serverLog);
            } catch (Exception failed) { // 서버가 과부하를 견디지 못한 것도 측정 결과다
                if (session.server.isAlive() && !outOfMemory(serverLog)) {
                    throw failed;
                }
                Files.writeString(directory.resolve("notes.txt"), spec + "\n과부하 중에 서버가 끝났거나 힙을 다 썼다: " + failed + "\n");
                return "overload-" + spec.name() + "," + spec.connections() + "," + spec.rate() + ",FAILED,서버 종료 또는 힙 고갈";
            }
        }
    }

    private void subscribe(StompConnection connection, long broadcast) throws Exception {
        if (connection.index < LoadRun.MEMBERS) {
            connection.subscribe("e", "/user/queue/errors");
        }
        connection.subscribeConfirmed("t", "/topic/chat/" + broadcast);
    }

    private String overload(LoadEnvironment environment, LoadSession session, ResourceSampler tool, long broadcast,
                            Map<String, Long> before, long wallStart, Path directory, Path serverLog)
            throws Exception {
        long windowEnd = send(session, broadcast);
        LoadRun.waitUntil(windowEnd);
        boolean drained = awaitDrained(session, windowEnd);
        long drainSeconds = (System.nanoTime() - windowEnd) / SECOND;
        awaitQuiet();
        session.connections.forEach(StompConnection::finishReceiving);
        // 복구 확인의 부하와 뒤늦게 시작한 SEND가 섞이지 않게 과부하 구간의 근거를 여기서 고정한다
        boolean[] lost = lostConnections();
        Starts starts = fixStarts(lost);
        Map<String, Long> after = counters(session);
        String serverSamples = session.server.command("samples");
        String toolSamples = tool.csv();

        long[] rowIds = new long[slots];
        int[] rows = storedRows(environment, broadcast, rowIds);
        boolean[] closed = enterRecovery(session.connections); // 확정 뒤 복구 전에 끊긴 연결도 넣는다
        Map<Integer, String> limitCloses = limitCloses(session); // 그 종료의 서버 근거까지 읽는다
        Reconnects reconnects = reconnect(closed,
                index -> session.reopen(index, this, connection -> subscribe(connection, broadcast)));
        boolean[] recovered = recoveredByAfterQuery(session, broadcast, rowIds);
        Recovery recovery = confirmNormalSending(session, broadcast, reconnects.failed());

        Usage server = Usage.of(serverSamples, wallStart, spec.measure() + (int) drainSeconds + 1);
        Usage toolUsage = Usage.of(toolSamples, wallStart, spec.measure() + (int) drainSeconds + 1);
        int[] senderOf = new int[slots];
        boolean[] rejectedNew = new boolean[slots];
        for (int slot = 0; slot < slots; slot++) {
            senderOf[slot] = slot % senders;
            rejectedNew[slot] = rejected.get(slot) != 0;
        }
        Verdict verdict = OverloadJudge.judge(new Messages(senderOf, starts.newSends(), rejectedNew, rows, recovered),
                ledger,
                new Server(limitCloses.keySet(), difference(before, after, "overloadRejections"),
                        difference(before, after, "lockTimeouts"), server.outboundMax(),
                        Long.parseLong(session.server.command("queue-capacity")), drained, outOfMemory(serverLog)),
                new Client(closed, busyNew.sum() + busyRetry.sum(), otherErrors.sum(), unidentifiedErrors.sum(),
                        identityMismatches.sum(), warmupFailures.sum() + warmupUndelivered,
                        RetryPlan.withinSendLimit(starts.at(), senders), starts.notStartedOnKept()), recovery);
        writeDetails(directory, serverSamples, toolSamples, wallStart, before, after, limitCloses, verdict);
        return summary(verdict, starts, server, toolUsage, before, after, limitCloses, drainSeconds, reconnects,
                recovery);
    }

    // ---- 전송 ----

    private void warmUp(LoadSession session, long broadcast) throws InterruptedException {
        int rate = Math.min(WARMUP_RATE, spec.rate());
        long start = System.nanoTime() + SECOND;
        for (Send send : SendSchedule.create(rate, spec.warmup(), senders, WARMUP_SEED)) {
            LoadRun.waitUntil(start + send.offsetNanos());
            UUID id = UUID.randomUUID();
            sent.put(id, WARMUP_MESSAGE);
            session.connections.get(send.sender()).chat(broadcast, LoadRun.body(id, "[w]"), nanos -> { });
        }
        long expected = (long) rate * spec.warmup() * spec.connections();
        long limit = start + (spec.warmup() + spec.collect()) * SECOND;
        while (warmupDeliveries.sum() < expected && System.nanoTime() - limit < 0) {
            Thread.sleep(5);
        }
        warmupUndelivered = expected - warmupDeliveries.sum();
    }

    /** 일정대로 보내고 구간이 끝나는 시각을 돌려준다. 연결이 끊긴 회원의 자리는 건너뛰고 센다. */
    private long send(LoadSession session, long broadcast) throws InterruptedException {
        List<Send> schedule = SendSchedule.create(spec.rate(), spec.measure(), senders, MEASURE_SEED);
        phase = Phase.OVERLOAD;
        long start = System.nanoTime() + SECOND / 5;
        for (int i = 0; i < slots; i++) {
            int slot = i;
            long due = start + schedule.get(slot).offsetNanos();
            LoadRun.waitUntil(due);
            StompConnection connection = session.connections.get(schedule.get(slot).sender());
            if (!connection.isOpen()) {
                skipped++;
                continue;
            }
            int original = RetryPlan.isRetrySlot(slot, senders) ? claimRetry(slot) : -1;
            int message = original < 0 ? claimNew(slot) : original;
            connection.chat(broadcast, LoadRun.body(ids[message], "[m-" + message + "]"), nanos -> {
                started(slot, nanos);
                if (fixedStarts == null) {
                    lateness.record(nanos - due);
                }
            });
        }
        return start + spec.measure() * SECOND;
    }

    void started(int slot, long nanos) {
        startedAt.set(slot, nanos);
    }

    /**
     * 근거를 확정할 때까지 실제로 시작한 SEND. 앞 전송이 끝나지 않은 연결에서는 맡은 SEND가 시작되지 못한다.
     *
     * @param at 자리마다 시작한 시각(0은 시작하지 않음)
     * @param newSends 새 메시지를 시작한 자리
     * @param retries 시작한 재전송 수
     * @param notStarted 맡았지만 시작하지 못한 SEND 수(재전송 포함)
     * @param notStartedOnKept 그 가운데 유지된 연결의 것
     */
    record Starts(long[] at, boolean[] newSends, long retries, long notStarted, long notStartedOnKept) {
    }

    /** 시작한 SEND를 확정한다. 이 뒤에 시작한 SEND의 저장·전달·통지·지연은 집계에 넣지 않는다. */
    Starts fixStarts(boolean[] lost) {
        long[] at = new long[slots];
        boolean[] newSends = new boolean[slots];
        long retries = 0;
        long waiting = 0;
        long waitingOnKept = 0;
        for (int slot = 0; slot < slots; slot++) {
            at[slot] = startedAt.get(slot);
            boolean started = at[slot] != 0;
            newSends[slot] = started && fresh.get(slot) != 0;
            retries += started && fresh.get(slot) == 0 ? 1 : 0;
            waiting += started ? 0 : 1;
            waitingOnKept += started || lost[slot % senders] ? 0 : 1; // 유지된 연결의 자리는 건너뛴 적이 없다
        }
        fixedStarts = at;
        return new Starts(at, newSends, retries, waiting - skipped, waitingOnKept);
    }

    /** 근거를 확정한 뒤에 시작한 SEND의 자리인지. */
    private boolean startedLate(int slot) {
        long[] fixed = fixedStarts;
        return fixed != null && fixed[slot] == 0;
    }

    /** 통지가 가리키는 자리. 재전송한 메시지의 통지는 재전송한 자리의 것이다. */
    private int noticeSlot(int message) {
        int retrySlot = retried.get(message) - 1;
        return retrySlot < 0 ? message : retrySlot;
    }

    int claimNew(int slot) {
        ids[slot] = UUID.randomUUID();
        sent.put(ids[slot], slot);
        fresh.set(slot, 1);
        return slot;
    }

    /** 다시 보낼 메시지를 고른다. 누군가에게 전달돼 저장이 확인된 것만 한 번씩 다시 보낸다. 없으면 -1이다. */
    int claimRetry(int slot) {
        int original = RetryPlan.original(slot, senders, message -> fresh.get(message) != 0
                && deliveredId.get(message) != 0 && retried.get(message) == 0);
        if (original >= 0) {
            retried.set(original, slot + 1);
        }
        return original;
    }

    // ---- 수신 ----

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        int content = LoadRun.indexOf(frame, LoadRun.CONTENT, 0);
        if (content < 0) {
            personalError(frame.toString());
            return;
        }
        int marker = content + LoadRun.CONTENT.length();
        char kind = frame.charAt(marker + 1);
        if (kind == 'w') {
            warmupDeliveries.increment();
            return;
        }
        int message = (int) LoadRun.number(frame, marker + "[m-".length());
        if (kind == 'r') {
            recoveryLedger.received(connection.index, message);
            return;
        }
        if (startedLate(message)) {
            return;
        }
        long messageId = LoadRun.number(frame, LoadRun.indexOf(frame, MESSAGE_ID, 0) + MESSAGE_ID.length());
        if (!deliveredId.compareAndSet(message, 0, messageId) && deliveredId.get(message) != messageId) {
            identityMismatches.increment();
        }
        ledger.received(connection.index, message);
        long started = startedAt.get(message);
        if (started != 0) {
            latency.record(nanos - started);
        }
    }

    /** 오류가 어느 전송의 것인지는 clientMessageId로 찾는다. 재전송은 첫 전송이 전달된 뒤에만 하므로 그 뒤에 온 오류는 재전송의 것이다. */
    private void personalError(String frame) {
        Matcher id = CLIENT_MESSAGE_ID.matcher(frame);
        Integer message = id.find() ? sent.get(UUID.fromString(id.group(1))) : null;
        Matcher found = CODE.matcher(frame);
        String code = found.find() ? found.group(1) : "(code 없음)";
        if (message == null) {
            unidentifiedErrors.increment();
        } else if (message == WARMUP_MESSAGE) {
            warmupFailures.increment();
        } else if (message == RECOVERY_MESSAGE) {
            recoveryErrors.increment();
        } else if (startedLate(noticeSlot(message))) {
            code += " (근거 확정 뒤에 시작한 SEND)"; // 시작하지 못한 SEND가 있던 것이므로 이 실행은 PASS가 아니다
        } else if (!code.equals(BUSY)) {
            otherErrors.increment();
        } else if (retried.get(message) != 0) {
            busyRetry.increment();
            return;
        } else {
            rejected.set(message, 1);
            busyNew.increment();
            return;
        }
        failures.merge(phase + " " + code, 1, Integer::sum);
    }

    @Override
    public void failure(StompConnection connection, boolean lostConnection, String detail) {
        failures.merge(phase + " " + detail, 1, Integer::sum);
        if (lostConnection && phase != Phase.RECOVERY) {
            disconnected.set(connection.index, 1);
        }
        switch (phase) {
            case WARMUP -> warmupFailures.increment();
            case RECOVERY -> {
                if (!lostConnection) {
                    recoveryErrors.increment();
                } else if (!handedOver.contains(connection)) { // 다시 연결하지 않고 복구 실패로 센다(재연결은 한 번뿐이다)
                    recoveryCloses.add(connection);
                }
            }
            case OVERLOAD -> {
                if (!lostConnection) { // 끊김은 서버 근거와 맞춰 판정한다
                    otherErrors.increment();
                }
            }
        }
    }

    /** 복구를 시작하기 전까지 끊긴 적이 있는 연결. */
    boolean[] lostConnections() {
        boolean[] lost = new boolean[spec.connections()];
        for (int i = 0; i < lost.length; i++) {
            lost[i] = disconnected.get(i) != 0;
        }
        return lost;
    }

    boolean rejectedNew(int message) {
        return rejected.get(message) != 0;
    }

    /** 새 전송 거부, 재전송 거부, 그 밖의 오류, 알 수 없는 오류, 워밍업 실패, 복구 중 오류. */
    long[] errorCounts() {
        return new long[] {busyNew.sum(), busyRetry.sum(), otherErrors.sum(), unidentifiedErrors.sum(),
                warmupFailures.sum(), recoveryErrors.sum()};
    }

    long receivedCount() {
        return ledger.receivedCount();
    }

    /** 정상 전송의 간격. 초당 10건이 기본이고, 회원이 적어 한 회원이 전송 제한에 걸릴 수 있으면 늘린다. */
    static long recoveryIntervalNanos(int senders) {
        return Math.max(SECOND / 10, MEMBER_GAP_NANOS / senders);
    }

    /**
     * 복구 단계로 바꾸고 재연결할 연결을 정한다. 그때까지 끊긴 기록이 있거나 이미 닫힌 연결이다. 단계를 먼저 바꾸므로 이 뒤의 종료는
     * {@link #recoveryProblems()}에 들어가 빠지지 않는다.
     */
    boolean[] enterRecovery(List<StompConnection> connections) {
        phase = Phase.RECOVERY;
        boolean[] closed = new boolean[spec.connections()];
        for (int i = 0; i < closed.length; i++) {
            closed[i] = disconnected.get(i) != 0 || !connections.get(i).isOpen();
            if (closed[i]) {
                handedOver.add(connections.get(i));
            }
        }
        return closed;
    }

    /** 복구 중 오류와, 재연결 명단을 만든 뒤 끊긴 연결 수. */
    long recoveryProblems() {
        long closes = recoveryCloses.stream().filter(closed -> !handedOver.contains(closed)).count(); // 명단에 넣기 전에 온 알림은 뺀다
        return recoveryErrors.sum() + closes;
    }

    void enterOverload() {
        phase = Phase.OVERLOAD;
    }

    UUID idOf(int message) {
        return ids[message];
    }

    // ---- 회복 ----

    /** 두 채널의 대기열과 실행 중인 작업이 세 번 이어서 0이면 밀린 일이 끝난 것으로 본다. */
    private static boolean awaitDrained(LoadSession session, long windowEnd) throws InterruptedException {
        int idle = 0;
        while (System.nanoTime() - windowEnd < DRAIN_LIMIT_SECONDS * SECOND) {
            Map<String, Long> now = counters(session);
            boolean empty = now.get("inboundQueue") + now.get("outboundQueue") + now.get("inboundActive")
                    + now.get("outboundActive") == 0;
            idle = empty ? idle + 1 : 0;
            if (idle == 3) {
                return true;
            }
            Thread.sleep(500);
        }
        return false;
    }

    /** 서버가 이미 보낸 것이 도구에 다 들어올 때까지, 수신이 3초 동안 늘지 않기를 기다린다(최대 30초). */
    private void awaitQuiet() throws InterruptedException {
        long previous = -1;
        for (int i = 0; i < 10 && previous != ledger.receivedCount(); i++) {
            previous = ledger.receivedCount();
            Thread.sleep(3_000);
        }
    }

    /** 끊긴 연결을 다시 연 결과. 실패가 이어져 시도하지 않은 연결은 어느 쪽에도 넣지 않는다. */
    record Reconnects(long succeeded, long failed) {
    }

    interface Reopen {
        void open(int index) throws Exception;
    }

    Reconnects reconnect(boolean[] lost, Reopen reopen) throws InterruptedException {
        long failed = 0;
        long succeeded = 0;
        for (int i = 0; i < lost.length && failed < RECONNECT_FAILURE_LIMIT; i++) {
            if (lost[i]) {
                try {
                    reopen.open(i);
                    succeeded++;
                } catch (InterruptedException stopped) {
                    throw stopped;
                } catch (Exception refused) {
                    failures.merge("RECONNECT " + refused, 1, Integer::sum);
                    failed++;
                }
            }
        }
        return new Reconnects(succeeded, failed);
    }

    /**
     * 저장된 본 측정 메시지가 {@code after} 조회에 모두 나오는지 첫 메시지부터 끝까지 한 번 훑는다. 응답은 누구에게나 같으므로 끊긴 연결마다 되풀이하지
     * 않는다.
     */
    private static boolean[] recoveredByAfterQuery(LoadSession session, long broadcast, long[] rowIds)
            throws Exception {
        long first = java.util.Arrays.stream(rowIds).filter(id -> id != 0).min().orElse(1);
        Set<Long> found = new HashSet<>();
        long after = first - 1;
        boolean more = true;
        while (more) {
            String page = session.get("/api/v1/broadcasts/" + broadcast + "/chats?size=100&after=" + after);
            Matcher id = MESSAGE_IDS.matcher(page);
            while (id.find()) {
                after = Long.parseLong(id.group(1));
                found.add(after);
            }
            more = page.contains("\"hasNext\":true");
        }
        boolean[] recovered = new boolean[rowIds.length];
        for (int i = 0; i < rowIds.length; i++) {
            recovered[i] = found.contains(rowIds[i]);
        }
        return recovered;
    }

    /** 초당 10건(회원이 적으면 더 느리게)으로 새 메시지를 보내 모든 연결(다시 연결한 것 포함)이 한 번씩 받는지 본다. */
    private Recovery confirmNormalSending(LoadSession session, long broadcast, long reconnectFailures)
            throws InterruptedException {
        long lastSend = 0;
        for (int slot = 0; slot < slots; slot++) {
            lastSend = Math.max(lastSend, startedAt.get(slot));
        }
        LoadRun.waitUntil(lastSend + 11 * SECOND); // 과부하 구간의 전송이 10초 제한에 걸리지 않게
        long start = System.nanoTime();
        long interval = recoveryIntervalNanos(senders);
        for (int i = 0; i < RECOVERY_MESSAGES; i++) {
            LoadRun.waitUntil(start + i * interval);
            UUID id = UUID.randomUUID();
            sent.put(id, RECOVERY_MESSAGE);
            session.connections.get(i % senders).chat(broadcast, LoadRun.body(id, "[r-" + i + "]"), nanos -> { });
        }
        long expected = (long) RECOVERY_MESSAGES * spec.connections();
        long limit = System.nanoTime() + RECOVERY_WAIT_SECONDS * SECOND;
        while (recoveryLedger.receivedCount() < expected && System.nanoTime() - limit < 0) {
            Thread.sleep(20);
        }
        Thread.sleep(500); // 중복이 뒤따르는지 본다
        long missing = 0;
        long duplicates = 0;
        for (int connection = 0; connection < spec.connections(); connection++) {
            for (int message = 0; message < RECOVERY_MESSAGES; message++) {
                int state = recoveryLedger.state(connection, message);
                missing += state == 0 ? 1 : 0;
                duplicates += state > 1 ? 1 : 0;
            }
        }
        return new Recovery(reconnectFailures, missing, duplicates, recoveryProblems());
    }

    // ---- 서버 근거 ----

    private static Map<String, Long> counters(LoadSession session) {
        Map<String, Long> values = new LinkedHashMap<>();
        for (String pair : session.server.command("counters").split(" ")) {
            String[] parts = pair.split("=");
            values.put(parts[0], Long.parseLong(parts[1]));
        }
        return values;
    }

    private static long difference(Map<String, Long> before, Map<String, Long> after, String name) {
        return after.get(name) - before.get(name);
    }

    private static Map<Integer, String> limitCloses(LoadSession session) {
        Map<Integer, String> closes = new LinkedHashMap<>();
        for (String pair : session.server.command("limit-closes").split(" ")) {
            if (!pair.isEmpty()) {
                String[] parts = pair.split("=");
                closes.put(Integer.parseInt(parts[0]), parts[1]);
            }
        }
        return closes;
    }

    private static boolean outOfMemory(Path serverLog) throws IOException {
        try (var lines = Files.lines(serverLog)) {
            return lines.anyMatch(line -> line.contains("OutOfMemoryError"));
        }
    }

    private int[] storedRows(LoadEnvironment environment, long broadcast, long[] rowIds) throws Exception {
        int[] rows = new int[slots];
        try (Connection db = environment.connect(); PreparedStatement sql = db.prepareStatement("SELECT id, "
                + "client_message_id, content FROM chat_messages WHERE broadcast_id = ? AND content LIKE '[m-%'")) {
            sql.setLong(1, broadcast);
            try (ResultSet row = sql.executeQuery()) {
                while (row.next()) {
                    Integer message = sent.get(row.getObject(2, UUID.class));
                    if (message == null || message < 0 || !row.getString(3).startsWith("[m-" + message + "]")) {
                        identityMismatches.increment();
                        continue;
                    }
                    rows[message]++;
                    rowIds[message] = row.getLong(1);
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

    private String summary(Verdict v, Starts starts, Usage server, Usage tool, Map<String, Long> before,
                           Map<String, Long> after, Map<Integer, String> limitCloses, long drainSeconds,
                           Reconnects reconnects, Recovery recovery) {
        long rejections = difference(before, after, "overloadRejections");
        long direct = difference(before, after, "directDeliveries");
        long buffer = limitCloses.values().stream().filter("buffer"::equals).count();
        long retrySends = starts.retries();
        Object[] values = {"overload-" + spec.name(), spec.connections(), spec.rate(), v.result(),
                String.join("; ", v.reasons()), v.newSends() + retrySends, v.newSends(), retrySends, v.newStored(),
                v.newRejected(), v.unknownWithSender(), busyRetry.sum(), retrySends - busyRetry.sum(), skipped,
                starts.notStarted(), v.expectedDeliveries(), ledger.receivedCount(), v.missingOnKept(),
                v.missingOnClosed(), v.duplicates(), v.limitDisconnects(), buffer, limitCloses.size() - buffer, v.otherDisconnects(), otherErrors.sum(),
                LoadRun.millis(latency.percentileNanos(50)), LoadRun.millis(latency.percentileNanos(95)),
                LoadRun.millis(latency.percentileNanos(99)), LoadRun.millis(latency.maxNanos()),
                latency.overflowCount(), rejections > 0, direct > 0, !limitCloses.isEmpty(), rejections,
                difference(before, after, "lockTimeouts"), direct, server.inboundMax(), server.outboundMax(),
                server.inboundActiveMax(), server.outboundActiveMax(), server.cores(), server.heapMaxMb(),
                server.gcMillis(), tool.cores(), tool.gcMillis(), Math.max(server.pcCpuMax(), tool.pcCpuMax()),
                LoadRun.millis(lateness.maxNanos()), drainSeconds, difference(before, after, "threadDumps"),
                difference(before, after, "threadDumpAttempts"), difference(before, after, "threadDumpMs"),
                reconnects.succeeded(), recovery.missing(), v.notInAfterQuery()};
        StringBuilder line = new StringBuilder();
        for (Object value : values) {
            line.append(line.isEmpty() ? "" : ",")
                    .append(value instanceof Double number ? String.format(Locale.ROOT, "%.2f", number) : value);
        }
        return line.toString();
    }

    private void writeDetails(Path directory, String serverSamples, String toolSamples, long wallStart,
                              Map<String, Long> before, Map<String, Long> after, Map<Integer, String> limitCloses,
                              Verdict verdict) throws IOException {
        Files.writeString(directory.resolve("server-resources.csv"),
                ResourceSampler.HEADER + "\n" + serverSamples.replace(' ', '\n') + "\n");
        Files.writeString(directory.resolve("tool-resources.csv"),
                ResourceSampler.HEADER + "\n" + toolSamples.replace(' ', '\n') + "\n");
        StringBuilder notes = new StringBuilder(spec + "\n" + verdict + "\noverload epochMs " + wallStart + "~"
                + (wallStart + spec.measure() * 1_000L) + "\ncounters before " + before + "\ncounters after " + after
                + "\nlimit closes by connection " + limitCloses + "\n");
        if (after.get("threadDumpAttempts") > 0) {
            notes.append("스레드 덤프가 서버를 잠깐 멈춰 이 실행의 지연과 대기열에 영향을 줬을 수 있다(threads-*.txt의 시각과 걸린 시간 참고)\n");
        }
        failures.forEach((detail, count) -> notes.append(count).append(" x ").append(detail).append('\n'));
        Files.writeString(directory.resolve("notes.txt"), notes);
    }
}
