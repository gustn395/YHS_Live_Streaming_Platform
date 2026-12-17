package chatload;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 조회 캐시 한도별로 접속자 수 집계와 메시지 전달이 브로커의 실제 등록과 같은지 본다(CH-D049 (3)·(6)). 성능은 재지 않는다. 메시지를 계속 보내는 중에
 * 다음 세 경우를 서로 다른 방송에서 만든다.
 * <ul>
 *   <li>{@code ordered}: 정상 순서. 구독 확인(RECEIPT)을 받은 뒤 해제하고, 해제가 처리될 시간을 둔 뒤 새 ID로 다시 구독한다</li>
 *   <li>{@code race-reused-id}: 쓰고 있는 구독 ID를 다른 방송에 다시 쓴다. 브로커는 두 번째 구독을 등록하지 않는다</li>
 *   <li>{@code race-register-release}: 새 ID의 등록과 해제를 기다리지 않고 이어 보낸다. 처리 순서가 바뀌어 등록이 남는 것 자체는 오류가 아니다</li>
 * </ul>
 * 경쟁이 끝난 직후({@code settled}), 접속 기록의 전체 갱신(20초)이 지난 뒤({@code later}), 그 연결들이 끝난 뒤({@code closed}) 세 번 대조한다.
 * 집계 오류는 API 값과 등록된 연결 수의 차이다. 전달 오류는 확인용 메시지와 구독(세션·구독 ID)의 조합마다 정확히
 * 한 번 받았는지로 센다(CH-D058 (5)). 수집이 끝난 뒤 온 확인용 메시지는 그 확인에도 다음 확인에도 넣지 않고 따로 센다({@code lateProbes}, 누적).
 * {@code failures}(누적)에는 개인 오류 큐로 온 오류도 들어간다.
 */
final class ConsistencyRun implements StompConnection.Listener {

    static final String HEADER = "cacheLimit,round,case,checkedAt,registeredConnections,registeredSubscriptions,"
            + "connectionCountApi,countError,probeMessages,deliveriesToRegistered,missingDeliveries,"
            + "duplicateDeliveries,unregisteredSubscriptionsReached,deliveriesToUnregistered,failures,lateProbes";

    private static final int SENDERS = 50;
    private static final int CONNECTIONS = 300;
    /** 연결당 누적 구독 상한(20) 안에서 쓴다. */
    private static final int RACE_CYCLES = 18;
    private static final int ORDERED_CYCLES = 3;
    private static final int ROUNDS = 3;
    private static final int PROBES = 10;
    /** 접속 기록은 최대 1초 간격으로 합쳐 쓴다(CH-D046). 늦은 처리까지 끝나도록 넉넉히 기다린다. */
    private static final long SETTLE_MILLIS = 4_000;
    private static final long LATER_MILLIS = 30_000;
    private static final Pattern COUNT = Pattern.compile("\"connectionCount\":(\\w+)");
    /** 브로커가 붙이는 message-id는 "세션 ID-일련번호"라 어느 세션의 어느 구독으로 온 메시지인지 알 수 있다. */
    private static final Pattern MESSAGE_ID = Pattern.compile("\nmessage-id:(.+)-\\d+\n");
    private static final Pattern SUBSCRIPTION = Pattern.compile("\nsubscription:(.+)\n");

    private final int cacheLimit;
    private static final Pattern PROBE = Pattern.compile("\"content\":\"\\[probe-(\\d+)]");

    /** 지금 확인하는 묶음에서 "세션 ID/구독 ID"가 확인용 메시지마다 받은 수. 이 객체를 잠그고 읽고 쓴다. */
    private final Map<String, int[]> probes = new HashMap<>();
    private int firstProbe;
    private boolean collecting;
    private long lateProbes;
    private final LongAdder failures = new LongAdder();

    ConsistencyRun(int cacheLimit) {
        this.cacheLimit = cacheLimit;
    }

    /** 회차가 끝날 때마다 {@link #HEADER} 순서의 줄들을 넘긴다. 뒤 회차가 실패해도 끝난 회차는 남는다. */
    void execute(LoadEnvironment environment, Path directory, Consumer<String> output) throws Exception {
        Files.createDirectories(directory);
        for (int round = 1; round <= ROUNDS; round++) {
            try (LoadSession session = new LoadSession(environment, cacheLimit, SENDERS,
                    directory.resolve("server-" + round + ".log"))) {
                StringBuilder result = new StringBuilder();
                round(environment, session, round, result);
                output.accept(result.toString());
            }
        }
    }

    private void round(LoadEnvironment environment, LoadSession session, int round, StringBuilder result)
            throws Exception {
        long ordered = environment.liveBroadcast(session.owner);
        long first = environment.liveBroadcast(session.owner);
        long reused = environment.liveBroadcast(session.owner);
        long raced = environment.liveBroadcast(session.owner);
        Map<String, Long> cases = new LinkedHashMap<>();
        cases.put("ordered", ordered);
        cases.put("race-reused-id", reused);
        cases.put("race-register-release", raced);

        session.open(SENDERS, this, connection -> connection.subscribe("e", "/user/queue/errors"));
        Thread traffic = new Thread(() -> traffic(session, List.copyOf(cases.values())), "chatload-traffic");
        traffic.setDaemon(true);
        traffic.start();
        try {
            race(session, ordered, first, reused, raced);
            Thread.sleep(2_000);
        } finally { // 연결 준비가 실패해도 다음 측정과 겹치지 않게 멈춘다
            traffic.interrupt();
            traffic.join();
        }

        Thread.sleep(SETTLE_MILLIS);
        check(session, round, "settled", cases, result);
        Thread.sleep(LATER_MILLIS);
        check(session, round, "later", cases, result);
        session.connections.subList(SENDERS, session.connections.size()).forEach(StompConnection::close);
        Thread.sleep(SETTLE_MILLIS);
        check(session, round, "closed", cases, result);
    }

    private void race(LoadSession session, long ordered, long first, long reused, long raced) throws Exception {
        session.open(CONNECTIONS, this, connection -> {
            String topic = "/topic/chat/" + ordered;
            for (int cycle = 0; cycle < ORDERED_CYCLES; cycle++) {
                connection.subscribeConfirmed("o" + cycle, topic);
                connection.unsubscribe("o" + cycle);
                Thread.sleep(300);
            }
            if (connection.index % 2 == 0) { // 절반은 구독한 채로, 절반은 해제한 채로 끝낸다
                connection.subscribeConfirmed("last", topic);
            }
        });
        session.open(CONNECTIONS, this, connection -> {
            connection.subscribeConfirmed("same", "/topic/chat/" + first);
            connection.subscribe("same", "/topic/chat/" + reused);
        });
        session.open(CONNECTIONS, this, connection -> {
            for (int cycle = 0; cycle < RACE_CYCLES; cycle++) {
                connection.subscribe("c" + cycle, "/topic/chat/" + raced);
                connection.unsubscribe("c" + cycle);
            }
        });
    }

    /** 회원마다 2초에 한 번씩 방송들에 번갈아 보낸다(초당 25건, 전송 제한 안). */
    private void traffic(LoadSession session, List<Long> broadcasts) {
        try {
            for (int i = 0; ; i++) {
                session.connections.get(i % SENDERS).chat(broadcasts.get(i % broadcasts.size()), body("[traffic]"),
                        nanos -> { });
                Thread.sleep(40);
            }
        } catch (InterruptedException finished) {
            Thread.currentThread().interrupt();
        }
    }

    private void check(LoadSession session, int round, String checkedAt, Map<String, Long> cases, StringBuilder result)
            throws Exception {
        int sender = 0;
        for (Map.Entry<String, Long> entry : cases.entrySet()) {
            long broadcast = entry.getValue();
            Set<String> registered = registered(session, broadcast);
            Matcher count = COUNT.matcher(session.get("/api/v1/broadcasts/" + broadcast + "/chats/connections"));
            if (!count.find()) {
                throw new IllegalStateException("접속자 수 응답의 형식이 다르다");
            }
            long connections = registered.stream().map(key -> key.substring(0, key.indexOf('/'))).distinct().count();
            int first = expectProbes();
            for (int i = 0; i < PROBES; i++) {
                session.connections.get(sender++).chat(broadcast, body("[probe-" + (first + i) + "]"), nanos -> { });
            }
            Thread.sleep(SETTLE_MILLIS);
            Tally tally = tally(registered);
            if (!registered.equals(registered(session, broadcast))) {
                throw new IllegalStateException("확인하는 동안 등록이 바뀌었다: " + entry.getKey());
            }
            result.append(String.join(",", values(round, entry.getKey(), checkedAt, connections, registered,
                    Long.parseLong(count.group(1)), tally))).append('\n');
        }
    }

    private List<String> values(int round, String name, String checkedAt, long connections, Set<String> registered,
                                long countApi, Tally tally) {
        List<String> values = new ArrayList<>(List.of(String.valueOf(cacheLimit), String.valueOf(round), name, checkedAt));
        for (long value : new long[] {connections, registered.size(), countApi, countApi - connections, PROBES,
                tally.toRegistered, tally.missing, tally.duplicates, tally.unregistered, tally.toUnregistered,
                failures.sum(), lateProbes()}) {
            values.add(String.valueOf(value));
        }
        return values;
    }

    /** 확인용 메시지 한 묶음의 수신 대조. */
    record Tally(long toRegistered, long missing, long duplicates, long unregistered, long toUnregistered) {
    }

    /** 새 묶음의 수집을 시작하고 첫 확인용 메시지의 번호를 돌려준다. */
    int expectProbes() {
        synchronized (probes) {
            probes.clear();
            firstProbe += PROBES;
            collecting = true;
            return firstProbe;
        }
    }

    long lateProbes() {
        synchronized (probes) {
            return lateProbes;
        }
    }

    long failures() {
        return failures.sum();
    }

    /** 묶음의 수집을 끝내고 대조한다. 이 뒤에 온 수신은 결과를 바꾸지 않는다. */
    Tally tally(Set<String> registered) {
        synchronized (probes) {
            collecting = false;
            long toRegistered = 0;
            long missing = 0;
            long duplicates = 0;
            for (String subscription : registered) {
                for (int times : probes.getOrDefault(subscription, new int[PROBES])) {
                    toRegistered += times;
                    missing += times == 0 ? 1 : 0;
                    duplicates += Math.max(0, times - 1);
                }
            }
            long unregistered = 0;
            long toUnregistered = 0;
            for (Map.Entry<String, int[]> received : probes.entrySet()) {
                if (!registered.contains(received.getKey())) {
                    unregistered++;
                    toUnregistered += Arrays.stream(received.getValue()).sum();
                }
            }
            return new Tally(toRegistered, missing, duplicates, unregistered, toUnregistered);
        }
    }

    /** 브로커에 실제로 등록된 "세션 ID/구독 ID". */
    private static Set<String> registered(LoadSession session, long broadcast) {
        String reply = session.server.command("registered /topic/chat/" + broadcast).trim();
        return reply.isEmpty() ? Set.of() : Set.of(reply.split(" "));
    }

    private static String body(String content) {
        return "{\"clientMessageId\":\"" + UUID.randomUUID() + "\",\"content\":\"" + content + "\"}";
    }

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        if (LoadRun.indexOf(frame, LoadRun.CONTENT, 0) < 0) { // 개인 오류 큐
            failures.increment();
            return;
        }
        Matcher probe = PROBE.matcher(frame);
        if (!probe.find()) {
            return;
        }
        Matcher session = MESSAGE_ID.matcher(frame);
        Matcher subscription = SUBSCRIPTION.matcher(frame);
        if (!session.find() || !subscription.find()) {
            failures.increment();
            return;
        }
        synchronized (probes) {
            int index = Integer.parseInt(probe.group(1)) - firstProbe;
            if (!collecting || index < 0) {
                lateProbes++;
            } else {
                probes.computeIfAbsent(session.group(1) + "/" + subscription.group(1), key -> new int[PROBES])[index]++;
            }
        }
    }

    @Override
    public void failure(StompConnection connection, boolean disconnected, String detail) {
        failures.increment();
    }
}
