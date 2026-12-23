package chatload;

import chatload.Rf08Main.Report;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1,000연결이 한꺼번에 끊긴 뒤 화면과 같은 정책으로 복구하는 데 걸리는 시간(FE-D164·D165·D167). 시도마다 화면과 같은 순서로 한다: 로그인 회원은
 * {@code /me} 확인 → WebSocket·STOMP CONNECT(10초) → 개인 오류 큐(로그인)·Topic 구독 → RECEIPT(5초) → 놓친 기록 조회. CSRF 토큰은 화면처럼
 * 쿠키 값을 다시 쓴다. 화면에 없는 재시도는 하지 않는다(기록 조회 실패는 따로 센다).
 *
 * <p>복구하는 동안 끊기지 않은 연결 하나가 계속 보낸다. 끝난 뒤 연결마다 "조회한 기록 ∪ 새 연결이 받은 메시지"가 서버에 저장된 전체와 같은지, 새
 * 연결이 같은 메시지를 두 번 받지 않았는지, 서버의 연결·구독·접속자 수가 실제 연결 수와 같은지 본다.
 */
final class ReconnectRun implements StompConnection.Listener {

    private static final int CLIENTS = 1_000;
    private static final int MEMBERS = 501; // 0~500번은 로그인 연결이다. 500번 회원은 계속 보내는 연결도 쓴다
    private static final long CONNECT_MILLIS = 10_000;
    private static final long RECEIPT_MILLIS = 5_000;
    private static final long LIMIT_SECONDS = 240; // 9번 모두 실패해도 대기 합계는 최대 151초다
    private static final long STOP_MILLIS = 10_000;

    static final class Client {
        volatile StompConnection connection;
        volatile CountDownLatch lost;
        volatile String error;
        volatile ReconnectPlan.Client result = new ReconnectPlan.Client(0, -1, -1, null);
        volatile Set<Long> history;
    }

    final Client[] clients = new Client[CLIENTS];
    final Map<StompConnection, List<Long>> received = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> failures = new ConcurrentHashMap<>();
    private final CountDownLatch settled = new CountDownLatch(CLIENTS);
    /** 끊기지 않고 계속 보내는 연결. */
    private volatile StompConnection sender;
    private final AtomicBoolean finished = new AtomicBoolean();

    Report execute(LoadEnvironment environment, Path directory) throws Exception {
        try (LoadSession session = new LoadSession(environment, 0, MEMBERS, directory.resolve("server.log"),
                SendProbe.OPTION); AutoCloseable connections = this::closeConnections;
                Workers workers = new Workers(STOP_MILLIS)) { // 스레드 → 연결 → 서버 순서로 닫는다
            long broadcast = session.broadcast();
            String topic = "/topic/chat/" + broadcast;
            session.open(CLIENTS, this, connection -> subscribe(connection, topic, connection.index < MEMBERS));
            sender = session.openAs(MEMBERS - 1, CLIENTS, this,
                    connection -> connection.subscribeConfirmed("t", topic));
            // 화면은 최신 30건을 들고 있다가 가장 오래된 것부터 다시 확인한다(FE-D167 (2))
            long after = HistoryRecovery.ids(session.get(path(broadcast) + "?size=30")).stream().mapToLong(Long::longValue)
                    .min().orElseThrow() - 1;
            session.server.command("pool-reset");

            List<StompConnection> previous = List.copyOf(session.connections);
            long startedAt = System.currentTimeMillis();
            long start = System.nanoTime();
            previous.forEach(StompConnection::close);
            Thread sending = workers.start("chatload-reconnect-send", () -> {
                while (!finished.get()) {
                    sender.chat(broadcast, LoadRun.body(UUID.randomUUID(), "[r]"), nanos -> { });
                    Thread.sleep(1_500); // 전송 제한에 걸리지 않는 간격
                }
            });
            for (int i = 0; i < CLIENTS; i++) {
                int index = i;
                clients[i] = new Client();
                clients[i].result = new ReconnectPlan.Client(0, -1, -1, index < MEMBERS ? false : null);
                workers.start("chatload-reconnect-" + i, () -> client(session, index, broadcast, topic, after, start));
            }
            boolean all = settled.await(LIMIT_SECONDS, TimeUnit.SECONDS);
            finished.set(true);
            sending.join(5_000);

            Report report = new Report();
            report.require(!sending.isAlive(), "복구 중 전송이 끝나지 않음");
            report.require(all, "제한 시간 안에 결과가 정해지지 않은 연결 " + settled.getCount() + "개");
            aggregate(report, workers, () -> {
                summarize(report);
                resources(report, session, startedAt, directory);
                verify(report, session, broadcast, topic, after);
            });
            return report;
        }
    }

    /**
     * 작업자를 모두 멈춰 결과가 더 바뀌지 않게 한 뒤에만 집계한다. 끝나지 않은 작업자가 있으면 집계하지 않고 실패로 적는다. 집계가 검증 메시지를
     * 받아야 하므로 연결은 여기서 닫지 않는다({@link #closeConnections}). 다시 연결할 작업자가 없으므로 집계가 끝났을 때 끊겨 있으면 실패다.
     */
    void aggregate(Report report, Workers workers, Workers.Task aggregation) throws Exception {
        long left = workers.stop();
        report.require(left == 0, "정리되지 않은 작업 스레드 " + left + "개");
        if (left > 0) {
            return;
        }
        aggregation.run();
        long lost = java.util.Arrays.stream(clients).filter(client -> client != null && client.connection != null
                && !client.connection.isOpen()).count();
        report.require(lost == 0, "집계가 끝났을 때 끊겨 있는 연결 " + lost + "개");
    }

    private void closeConnections() {
        for (Client client : clients) {
            StompConnection connection = client == null ? null : client.connection;
            if (connection != null) {
                connection.close();
            }
        }
        if (sender != null) {
            sender.close();
        }
    }

    /** 화면 하나. 연결된 뒤에도 끊기면 같은 정책으로 다시 연결한다. */
    private void client(LoadSession session, int index, long broadcast, String topic, long after, long start)
            throws Exception {
        Client client = clients[index];
        boolean member = index < MEMBERS;
        int failed = 1; // 끊긴 것
        int attempts = 0;
        boolean reported = false;
        while (!ReconnectPlan.stops(failed)) {
            Thread.sleep(ReconnectPlan.delayMillis(failed, ThreadLocalRandom.current().nextDouble()));
            attempts++;
            String[] stage = {"회원 확인"};
            StompConnection connection = null;
            client.error = null;
            client.lost = new CountDownLatch(1);
            try {
                boolean confirmed = member && confirm(session, index);
                stage[0] = "TCP·WebSocket";
                connection = session.dial(member ? index : -1, index, this, CONNECT_MILLIS,
                        () -> stage[0] = "STOMP CONNECT");
                client.connection = connection;
                stage[0] = "SUBSCRIBE";
                subscribe(connection, topic, confirmed);
                long receipt = (System.nanoTime() - start) / 1_000;
                HistoryRecovery.Recovered history = recover(session, broadcast, after);
                client.history = history == null ? null : history.messageIds();
                client.result = new ReconnectPlan.Client(attempts, receipt,
                        history == null ? -1 : (history.finishedNanos() - start) / 1_000, member ? confirmed : null);
                if (!reported) {
                    reported = true;
                    settled.countDown();
                }
                long connected = System.nanoTime();
                client.lost.await();
                failures.computeIfAbsent("연결된 뒤 끊김: " + client.error, key -> new LongAdder()).increment();
                if (System.nanoTime() - connected >= TimeUnit.MILLISECONDS.toNanos(ReconnectPlan.STABLE_MILLIS)) {
                    failed = 0;
                }
            } catch (InterruptedException stopped) {
                return;
            } catch (Exception problem) {
                String error = client.error;
                failures.computeIfAbsent(error != null && error.contains("ERROR") ? stage[0] + ": " + error
                        : ReconnectPlan.failure(stage[0], problem), key -> new LongAdder()).increment();
                if (connection != null) {
                    connection.close();
                }
                if (error != null && error.contains("AUTH_ACCESS_DENIED")) {
                    client.connection = null;
                    break; // 화면은 바로 멈춘다
                }
            }
            client.connection = null;
            client.history = null; // 다음 시도가 끝나지 않은 채 멈추면 이전 연결의 기록으로 누락을 판정하지 않는다
            client.result = new ReconnectPlan.Client(attempts, -1, -1, member ? false : null);
            failed++;
        }
        if (!reported) {
            settled.countDown();
        }
    }

    /** 실패를 단계 이름으로 세고 {@code otherwise}를 돌려준다. 중단은 실패로 세지 않고 그대로 던져 스레드를 끝낸다. */
    <T> T orRecord(String stage, T otherwise, Callable<T> step) throws InterruptedException {
        try {
            return step.call();
        } catch (InterruptedException stopped) {
            throw stopped;
        } catch (Exception failed) {
            failures.computeIfAbsent(ReconnectPlan.failure(stage, failed), key -> new LongAdder()).increment();
            return otherwise;
        }
    }

    /** 실패하면 화면처럼 읽기 전용으로 연결한다(FE-D165 (4)). 연결 실패로 세지 않고 따로 적는다. */
    private boolean confirm(LoadSession session, int member) throws InterruptedException {
        return orRecord("회원 확인(시도마다 셈)", false, () -> {
            session.get("/api/v1/members/me", member);
            return true;
        });
    }

    private static void subscribe(StompConnection connection, String topic, boolean member) throws Exception {
        if (member) {
            connection.subscribe("e", "/user/queue/errors");
        }
        connection.subscribeAsync("t", topic, nanos -> { }).get(RECEIPT_MILLIS, TimeUnit.MILLISECONDS);
    }

    private HistoryRecovery.Recovered recover(LoadSession session, long broadcast, long after)
            throws InterruptedException {
        return orRecord("기록 복구", null, () -> HistoryRecovery.recover((cursor, limit) ->
                session.getWithin(page(broadcast, cursor), limit), after, System::nanoTime));
    }

    /** 서버에 저장된 전체. 화면의 복구가 아니라 대조 기준이므로 한도를 두지 않는다. */
    private static Set<Long> history(LoadSession session, long broadcast, long after) throws Exception {
        Set<Long> found = new HashSet<>();
        long cursor = after;
        while (true) {
            String body = session.get(page(broadcast, cursor));
            found.addAll(HistoryRecovery.ids(body));
            OptionalLong next = HistoryRecovery.next(body);
            if (next.isEmpty()) {
                return found;
            }
            cursor = next.getAsLong();
        }
    }

    private void summarize(Report report) {
        List<ReconnectPlan.Client> results = java.util.Arrays.stream(clients).map(client -> client.result).toList();
        ReconnectPlan.Summary summary = ReconnectPlan.summarize(results);
        report.add("first_attempt_success_percent", summary.firstAttemptPercent());
        report.add("connected_percent", summary.connectedPercent());
        report.add("history_recovered_percent", summary.historyPercent());
        report.add("members", summary.members());
        report.add("members_can_send", summary.canSend());
        report.add("members_can_send_percent", 100.0 * summary.canSend() / summary.members());
        report.add("members_read_only", summary.readOnlyMembers());
        report.add("unrecovered", summary.unrecovered());
        report.add("attempts_total", summary.attempts());
        report.add("attempts_max", summary.maxAttempts());
        report.add("all_recovered_ms", summary.allRecoveredMicros() / 1_000.0);
        report.percentiles("receipt", results.stream().map(ReconnectPlan.Client::receiptMicros).filter(v -> v >= 0).toList());
        report.percentiles("history", results.stream().map(ReconnectPlan.Client::historyMicros).filter(v -> v >= 0).toList());
        failures.forEach((name, count) -> report.add("failure[" + name + "]", count.sum()));
        report.require(summary.unrecovered() == 0, "복구하지 못한 연결 " + summary.unrecovered() + "개");
    }

    /** 복구하는 동안의 1초 표본. 이 PC에서 클라이언트 1,000개와 서버·DB가 CPU를 나눠 쓰므로 PC 전체 사용률을 함께 본다. */
    private static void resources(Report report, LoadSession session, long startedAt, Path directory) throws Exception {
        String samples = session.server.command("samples");
        Files.writeString(directory.resolve("samples.csv"), ResourceSampler.HEADER + "\n" + samples.replace(' ', '\n'));
        List<long[]> during = java.util.Arrays.stream(samples.split(" "))
                .map(line -> java.util.Arrays.stream(line.split(",")).mapToLong(Long::parseLong).toArray())
                .filter(sample -> sample[0] >= startedAt).toList();
        report.add("pc_cpu_max_percent", during.stream().mapToLong(sample -> sample[7]).max().orElse(-1));
        report.add("server_inbound_queue_max", during.stream().mapToLong(sample -> sample[5]).max().orElse(-1));
        report.add("server_inbound_active_max", during.stream().mapToLong(sample -> sample[8]).max().orElse(-1));
        if (during.size() > 1) {
            long[] last = during.get(during.size() - 1);
            report.add("server_cpu_cores", (last[1] - during.get(0)[1]) / (double) (last[0] - during.get(0)[0]));
        }
    }

    private void verify(Report report, LoadSession session, long broadcast, String topic, long after) throws Exception {
        for (int i = 0; i < 3; i++) { // 모두 복구한 뒤의 메시지
            Thread.sleep(1_500);
            sender.chat(broadcast, LoadRun.body(UUID.randomUUID(), "[r]"), nanos -> { });
        }
        Thread.sleep(3_000); // 전달과 접속자 수 반영(변경은 1초마다 모아 쓴다)
        String[] pool = session.server.command("pool").split(" ");
        report.add("pool_pending_max", Double.parseDouble(pool[0]));
        report.add("pool_pending_longest_ms", Double.parseDouble(pool[1]));
        report.require(pool[2].equals("0"), "DB 연결 획득 시간 초과 " + pool[2] + "건");

        Set<Long> saved = history(session, broadcast, after);
        long live = 1;
        long missing = 0;
        long duplicated = 0;
        long unchecked = 0;
        for (Client client : clients) {
            if (client.connection == null) {
                continue;
            }
            live++;
            List<Long> direct = List.copyOf(received.getOrDefault(client.connection, List.of()));
            duplicated += direct.size() - new HashSet<>(direct).size();
            if (client.history == null) {
                unchecked++;
                continue;
            }
            Set<Long> seen = new HashSet<>(client.history);
            seen.addAll(direct);
            missing += saved.stream().filter(id -> !seen.contains(id)).count();
        }
        report.add("messages_checked", saved.size());
        report.add("missing", missing);
        report.add("duplicated", duplicated);
        report.require(missing == 0, "기록 조회와 실시간 수신을 합쳐도 빠진 메시지 " + missing + "건");
        report.require(duplicated == 0, "새 연결이 두 번 받은 메시지 " + duplicated + "건");
        report.require(unchecked == 0, "기록 조회에 실패해 누락을 확인하지 못한 연결 " + unchecked + "개");
        String[] registered = session.server.command("registered " + topic).trim().split(" ");
        long sessions = java.util.Arrays.stream(registered).map(entry -> entry.split("/")[0]).distinct().count();
        equal(report, "Topic 구독", registered.length, live);
        equal(report, "구독한 세션", sessions, live);
        equal(report, "서버의 WebSocket 연결", Long.parseLong(session.server.command("sessions")), live);
        Matcher count = Pattern.compile("\"\\w*[cC]ount\\w*\":(\\d+)").matcher(session.get(path(broadcast) + "/connections"));
        equal(report, "접속자 수 API", count.find() ? Long.parseLong(count.group(1)) : -1, live);
    }

    private static void equal(Report report, String name, long actual, long expected) {
        report.add("count[" + name + "]", actual);
        report.require(actual == expected, name + " " + actual + "개(실제 연결 " + expected + "개)");
    }

    private static String page(long broadcast, long after) {
        return path(broadcast) + "?size=100&after=" + after;
    }

    private static String path(long broadcast) {
        return "/api/v1/broadcasts/" + broadcast + "/chats";
    }

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        received.computeIfAbsent(connection, key -> Collections.synchronizedList(new ArrayList<>()))
                .addAll(HistoryRecovery.ids(frame));
    }

    @Override
    public void failure(StompConnection connection, boolean disconnected, String detail) {
        if (connection.index >= CLIENTS || clients[connection.index] == null) {
            failures.computeIfAbsent("끊기지 않아야 할 연결: " + detail, key -> new LongAdder()).increment();
            return;
        }
        Client client = clients[connection.index];
        if (!disconnected || client.error == null) {
            client.error = detail;
        }
        if (disconnected && client.lost != null) {
            client.lost.countDown();
        }
    }
}
