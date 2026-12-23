package chatload;

import chatload.Rf08Main.Report;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 접속자 수 전체 갱신이 방송 수에 따라 얼마나 늘어나는지(가벼운 측정). 연결은 1,000개로 두고 구독한 방송 수만 바꾼다. 회차마다 10번이라 p95는
 * 병목을 찾는 데만 쓴다. 주기 갱신은 끄고 명령으로만 갱신한다.
 */
final class PresenceRun implements StompConnection.Listener {

    private static final int CONNECTIONS = 1_000;
    private static final int REFRESHES = 10;

    private final int run;
    private final List<String> failures = Collections.synchronizedList(new ArrayList<>());

    PresenceRun(int run) {
        this.run = run;
    }

    Report execute(LoadEnvironment environment, Path directory) throws Exception {
        try (LoadSession session = new LoadSession(environment, 0, 1, directory.resolve("server.log"),
                SendProbe.OPTION, "--chat.presence.enabled=false")) {
            List<Long> broadcasts = new ArrayList<>();
            for (int i = 0; i < CONNECTIONS; i++) {
                broadcasts.add(environment.liveBroadcast(session.owner));
            }
            session.open(CONNECTIONS, this, connection -> { });
            Report report = new Report();
            List<Integer> sizes = new ArrayList<>(List.of(10, 100, 1_000));
            Collections.rotate(sizes, run - 1);
            for (int size : sizes) {
                for (StompConnection connection : session.connections) {
                    connection.subscribeConfirmed("p" + size, "/topic/chat/" + broadcasts.get(connection.index % size));
                }
                Thread.sleep(3_000); // 구독 때 쌓인 변경 기록이 끝나기를 기다린다
                measure(report, session, size);
                session.connections.forEach(connection -> connection.unsubscribe("p" + size));
                Thread.sleep(3_000);
            }
            report.require(failures.isEmpty(), "오류·끊김 " + failures.size() + "건 " + failures.stream().distinct().toList());
            return report;
        }
    }

    private void measure(Report report, LoadSession session, int size) throws Exception {
        List<Long> total = new ArrayList<>();
        List<Long> statements = new ArrayList<>();
        List<Long> sql = new ArrayList<>();
        List<Long> store = new ArrayList<>();
        for (int i = 0; i <= REFRESHES; i++) {
            String[] values = session.server.command("presence-refresh " + size).split(" ");
            report.require(values[3].equals(String.valueOf(size)), "방송 " + size + "개 중 " + values[3] + "개만 기록");
            if (i == 0) { // 첫 갱신은 예열이다
                continue;
            }
            total.add(Long.parseLong(values[0]));
            sql.add(Long.parseLong(values[2]));
            store.add(Long.parseLong(values[4]));
            statements.add(Long.parseLong(values[1]));
        }
        report.add("presence_" + size + "_sql_count_min", Collections.min(statements));
        report.add("presence_" + size + "_sql_count_max", Collections.max(statements));
        report.percentiles("presence_" + size + "_total", total);
        report.percentiles("presence_" + size + "_sql", sql);
        report.percentiles("presence_" + size + "_redis", store);
    }

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        // 보내는 메시지가 없다
    }

    @Override
    public void failure(StompConnection connection, boolean disconnected, String detail) {
        failures.add((disconnected ? "끊김 " : "ERROR ") + detail);
    }
}
