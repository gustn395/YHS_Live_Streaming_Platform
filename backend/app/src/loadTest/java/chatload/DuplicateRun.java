package chatload;

import chatload.DuplicateJudge.Observed;
import chatload.Rf08Main.Report;
import chatload.SendTrace.Row;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 새 메시지·순차 재전송·동시 재전송과 SEND별 SQL 수. 회원 100명이 연결을 두 개씩 가지고 모두 한 방송을 구독한다. 한 번에 하나(또는
 * 한 쌍)만 보내므로 부하가 아니라 경로별 비용과 정합성을 본다.
 */
final class DuplicateRun implements StompConnection.Listener {

    private static final int MEMBERS = 100;
    private static final int SEQUENTIAL = 50;
    private static final int GAP_MILLIS = 100;
    private static final Pattern ID = Pattern.compile("\"clientMessageId\":\"([0-9a-fA-F-]{36})\"");

    private static final String MARKER = "[d-";

    /** 보낸 순서대로의 clientMessageId. 순서가 본문 표식의 번호다(전파 메시지에는 clientMessageId가 없다). */
    private final List<String> ids = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** 표식 번호 → 연결마다 받은 건수. */
    private final Map<Integer, AtomicIntegerArray> deliveries = new ConcurrentHashMap<>();
    private final Map<String, Integer> errors = new ConcurrentHashMap<>();
    private final List<String> failures = java.util.Collections.synchronizedList(new ArrayList<>());

    Report execute(LoadEnvironment environment, Path directory) throws Exception {
        try (LoadSession session = new LoadSession(environment, 0, MEMBERS, directory.resolve("server.log"),
                SendProbe.OPTION)) {
            long broadcast = session.broadcast();
            for (int i = 0; i < MEMBERS * 2; i++) {
                session.connections.add(session.openAs(i % MEMBERS, i, this, connection -> {
                    connection.subscribe("e", "/user/queue/errors");
                    connection.subscribeConfirmed("t", "/topic/chat/" + broadcast);
                }));
            }
            for (int i = 0; i < MEMBERS; i++) { // 예열: 측정에 쓰지 않는 새 메시지
                session.connections.get(i).chat(broadcast, LoadRun.body(UUID.randomUUID(), "[w]"), nanos -> { });
                Thread.sleep(GAP_MILLIS / 2);
            }
            Thread.sleep(10_000); // 전송 제한의 긴 창(10초)을 비운다
            session.server.command("trace-reset");

            List<String> sequential = new ArrayList<>();
            for (int i = 0; i < SEQUENTIAL; i++) {
                sequential.add(send(session, broadcast, UUID.randomUUID(), i));
            }
            for (int i = 0; i < SEQUENTIAL; i++) {
                send(session, broadcast, UUID.fromString(sequential.get(i)), i);
            }
            Thread.sleep(2_000);
            List<Row> sequentialRows = trace(session, directory.resolve("trace-sequential.csv"));
            session.server.command("trace-reset");
            List<String> pairs = new ArrayList<>();
            for (int i = 0; i < MEMBERS; i++) {
                pairs.add(send(session, broadcast, UUID.randomUUID(), i, i + MEMBERS));
            }
            Thread.sleep(2_000);
            List<Row> pairRows = trace(session, directory.resolve("trace-concurrent.csv"));
            session.connections.forEach(StompConnection::finishReceiving);

            Report report = new Report();
            for (String result : List.of("SENT", "DUPLICATE")) {
                List<Row> rows = sequentialRows.stream().filter(row -> row.result().equals(result)).toList();
                String name = "sequential_" + result.toLowerCase();
                report.add(name + "_count", rows.size());
                report.percentiles(name + "_server_total", rows.stream().map(Row::totalMicros).toList());
                report.percentiles(name + "_transaction", rows.stream().map(Row::transactionMicros).toList());
                rows.stream().collect(Collectors.groupingBy(Row::statements, Collectors.counting()))
                        .forEach((count, n) -> report.add(name + "_sql_" + count, n));
            }
            judge(report, environment, "순차", sequential, sequentialRows);
            judge(report, environment, "동시", pairs, pairRows);
            report.add("concurrent_pairs", pairs.size());
            report.add("concurrent_pairs_overlapped", rowsById(pairRows).values().stream()
                    .filter(rows -> rows.size() == 2 && rows.get(0).overlaps(rows.get(1))).count());
            report.percentiles("concurrent_duplicate_first_lock", pairRows.stream()
                    .filter(row -> row.result().equals("DUPLICATE")).map(Row::firstLockMicros).toList());
            report.require(failures.isEmpty(), "오류·끊김 " + failures);
            return report;
        }
    }

    /** 요청의 표식 번호. 같은 clientMessageId는 같은 번호라 재전송의 본문이 처음과 같다. */
    int sent(String id) {
        if (!ids.contains(id)) {
            ids.add(id);
        }
        return ids.indexOf(id);
    }

    List<Integer> deliveries(String id) {
        AtomicIntegerArray counts = deliveries.getOrDefault(ids.indexOf(id), new AtomicIntegerArray(MEMBERS * 2));
        List<Integer> perConnection = new ArrayList<>();
        for (int i = 0; i < counts.length(); i++) {
            perConnection.add(counts.get(i));
        }
        return perConnection;
    }

    private String send(LoadSession session, long broadcast, UUID id, int... connections)
            throws InterruptedException {
        String body = LoadRun.body(id, MARKER + sent(id.toString()) + "]");
        for (int connection : connections) {
            session.connections.get(connection).chat(broadcast, body, nanos -> { });
        }
        Thread.sleep(GAP_MILLIS);
        return id.toString();
    }

    private static List<Row> trace(LoadSession session, Path file) throws Exception {
        session.server.command("trace " + file.toAbsolutePath());
        return Files.readAllLines(file).stream().skip(1).map(Row::parse).toList();
    }

    private static Map<String, List<Row>> rowsById(List<Row> rows) {
        return rows.stream().collect(Collectors.groupingBy(Row::id));
    }

    private void judge(Report report, LoadEnvironment environment, String kind, List<String> ids, List<Row> rows)
            throws Exception {
        Map<String, List<Row>> byId = rowsById(rows);
        try (Connection db = environment.connect(); PreparedStatement sql = db.prepareStatement(
                "SELECT count(*) FROM chat_messages WHERE client_message_id = ?::uuid")) {
            for (String id : ids) {
                sql.setString(1, id);
                int stored;
                try (ResultSet row = sql.executeQuery()) {
                    row.next();
                    stored = row.getInt(1);
                }
                List<String> problems = DuplicateJudge.problems(new Observed(stored, deliveries(id),
                        byId.getOrDefault(id, List.of()).stream().map(Row::result).toList(), errors.getOrDefault(id, 0)));
                problems.forEach(problem -> report.problems().add(kind + ": " + problem));
            }
        }
    }

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        int content = LoadRun.indexOf(frame, LoadRun.CONTENT, 0);
        if (content < 0) { // 개인 오류
            Matcher id = ID.matcher(frame);
            if (id.find()) {
                errors.merge(id.group(1), 1, Integer::sum);
            } else {
                failures.add(Arrays.toString(frame.toString().split("\n")));
            }
            return;
        }
        int marker = content + LoadRun.CONTENT.length();
        if (frame.charAt(marker + 1) == 'd') {
            int number = (int) LoadRun.number(frame, marker + MARKER.length());
            deliveries.computeIfAbsent(number, key -> new AtomicIntegerArray(MEMBERS * 2))
                    .incrementAndGet(connection.index);
        }
    }

    @Override
    public void failure(StompConnection connection, boolean disconnected, String detail) {
        failures.add(detail);
    }
}
