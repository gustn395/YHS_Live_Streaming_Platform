package chatload;

import chatload.Rf08Main.Report;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * 동시 구독과 전체 끊김 뒤 재연결(가벼운 측정). 구독 성공은 <b>서버가 브로커 등록을 확인하고 보낸 RECEIPT(CH-D041)를 받은 때</b>다. 그 뒤
 * 브로커의 실제 등록 수와 확인용 메시지 수신 수로 한 번 더 확인한다. SUBSCRIBE를 보낸 것만으로는 성공으로 세지 않는다.
 */
final class SubscribeRun implements StompConnection.Listener {

    private static final int CONNECTIONS = 1_000;
    private static final int TIMEOUT_SECONDS = 15;

    /** 확인용 메시지 하나와 그것을 받아야 할 현재 연결. 받은 연결 번호를 확인마다 따로 모아 이전 확인의 늦은 콜백이 섞이지 않는다. */
    private record Probe(String marker, List<StompConnection> connections, List<Integer> received) {
    }

    private volatile Probe probe = new Probe("", List.of(), List.of());
    private final List<String> failures = Collections.synchronizedList(new ArrayList<>());

    Report execute(LoadEnvironment environment, Path directory) throws Exception {
        try (LoadSession session = new LoadSession(environment, 0, 1, directory.resolve("server.log"),
                SendProbe.OPTION)) {
            long broadcast = session.broadcast();
            String topic = "/topic/chat/" + broadcast;
            session.open(CONNECTIONS, this, connection -> { });
            Report report = new Report();

            session.server.command("pool-reset");
            List<Long> confirmed = Collections.synchronizedList(new ArrayList<>());
            List<CompletableFuture<Void>> pending = new ArrayList<>();
            for (StompConnection connection : session.connections) {
                long[] sent = new long[1];
                pending.add(connection.subscribeAsync("t", topic, nanos -> sent[0] = nanos)
                        .thenRun(() -> confirmed.add((System.nanoTime() - sent[0]) / 1_000)));
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
            for (CompletableFuture<Void> subscription : pending) {
                try {
                    subscription.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (TimeoutException | ExecutionException failed) {
                    failures.add("구독 확인 실패 " + failed.getClass().getSimpleName());
                }
            }
            report.percentiles("subscribe_receipt", List.copyOf(confirmed));
            verify(report, session, "subscribe", broadcast, topic);

            session.server.command("pool-reset");
            reconnect(report, session, topic);
            verify(report, session, "reconnect", broadcast, topic);
            failures.stream().collect(Collectors.groupingBy(f -> f, TreeMap::new, Collectors.counting()))
                    .forEach((detail, count) -> report.problems().add(count + "건 " + detail));
            return report;
        }
    }

    /** 모든 연결을 한꺼번에 끊고 바로 다시 연결·구독한다. 연결 시작부터 RECEIPT까지를 잰다. */
    private void reconnect(Report report, LoadSession session, String topic) throws Exception {
        session.connections.forEach(StompConnection::close);
        ExecutorService opening = Executors.newFixedThreadPool(CONNECTIONS, task -> {
            Thread thread = new Thread(null, task, "chatload-reconnect", 256 * 1024);
            thread.setDaemon(true);
            return thread;
        });
        List<Long> restored = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(CONNECTIONS);
        for (int i = 0; i < CONNECTIONS; i++) {
            int index = i;
            opening.execute(() -> {
                try {
                    start.await();
                    long begin = System.nanoTime();
                    session.reopen(index, this, connection -> connection.subscribeConfirmed("t", topic));
                    restored.add((System.nanoTime() - begin) / 1_000);
                } catch (Exception failed) {
                    Throwable cause = failed.getCause() == null ? failed : failed.getCause();
                    failures.add("재연결 실패 " + cause.getClass().getSimpleName());
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        if (!done.await(TIMEOUT_SECONDS * 4L, TimeUnit.SECONDS)) {
            failures.add("재연결이 제한 시간 안에 끝나지 않음");
        }
        opening.shutdownNow();
        report.percentiles("reconnect_to_receipt", List.copyOf(restored));
    }

    List<Integer> probed() {
        return List.copyOf(probe.received());
    }

    /** 확인용 메시지 한 번을 시작한다. 그 뒤의 수신만 {@link #probed()}에 남는다. */
    String beginProbe(List<StompConnection> connections) {
        String marker = "[p-" + UUID.randomUUID() + "]";
        probe = new Probe(marker, List.copyOf(connections), Collections.synchronizedList(new ArrayList<>()));
        return marker;
    }

    private void verify(Report report, LoadSession session, String name, long broadcast, String topic)
            throws Exception {
        String[] pool = session.server.command("pool").split(" ");
        report.add(name + "_pool_pending_max", Double.parseDouble(pool[0]));
        report.add(name + "_pool_pending_longest_ms", Double.parseDouble(pool[1]));
        report.require(pool[2].equals("0"), name + ": DB 연결 획득 시간 초과 누적 " + pool[2] + "건");
        long registered = session.server.command("registered " + topic).split(" ").length;
        report.add(name + "_registered", registered);
        report.require(registered == CONNECTIONS, name + ": 브로커 등록 " + registered + "개");
        String marker = beginProbe(session.connections);
        session.connections.get(0).chat(broadcast, LoadRun.body(UUID.randomUUID(), marker), nanos -> { });
        for (int i = 0; i < 100 && probed().size() < CONNECTIONS; i++) {
            Thread.sleep(50);
        }
        Thread.sleep(300);
        List<Integer> received = probed();
        long distinct = received.stream().distinct().count();
        report.add(name + "_probe_received", received.size());
        report.require(distinct == CONNECTIONS && received.size() == CONNECTIONS,
                name + ": 확인용 메시지 수신 " + received.size() + "건(연결 " + distinct + "개)");
    }

    @Override
    public void message(StompConnection connection, CharSequence frame, long nanos) {
        Probe current = probe;
        if (connection.index < current.connections().size() && current.connections().get(connection.index) == connection
                && LoadRun.indexOf(frame, LoadRun.CONTENT + current.marker(), 0) >= 0) {
            current.received().add(connection.index);
        }
    }

    @Override
    public void failure(StompConnection connection, boolean disconnected, String detail) {
        failures.add((disconnected ? "끊김 " : "ERROR ") + detail);
    }
}
