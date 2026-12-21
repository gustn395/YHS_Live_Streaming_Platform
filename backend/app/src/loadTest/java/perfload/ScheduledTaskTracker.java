package perfload;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.config.Task;
import org.springframework.scheduling.config.TaskExecutionOutcome;

/**
 * 측정 서버 안에서 등록된 주기 작업의 실행 결과({@link Task#getLastExecutionOutcome()})를 짧은 간격으로 읽어 작업별 실행 시간과 시작
 * 지연을 모은다(RF-04 F28·F57). 시작 시각은 Spring이 기록한 값이고, 끝난 시각은 상태가 끝남으로 바뀐 것을 본 시각이라 최대
 * {@link #POLL} 만큼 늦다. 고정 지연 작업의 시작 지연 = 이번 시작 − (지난 끝 + 주기).
 */
final class ScheduledTaskTracker {

    static final Duration POLL = Duration.ofMillis(5);

    private final Collection<ScheduledTaskHolder> holders;
    private final Map<String, Track> tracks = new TreeMap<>();

    ScheduledTaskTracker(Collection<ScheduledTaskHolder> holders) {
        this.holders = List.copyOf(holders);
    }

    void start() {
        Thread poller = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                poll();
                try {
                    Thread.sleep(POLL.toMillis());
                } catch (InterruptedException ex) {
                    return;
                }
            }
        }, "perfload-scheduled-task-tracker");
        poller.setDaemon(true);
        poller.start();
    }

    private synchronized void poll() {
        Instant now = Instant.now();
        for (ScheduledTaskHolder holder : holders) {
            for (ScheduledTask scheduled : holder.getScheduledTasks()) {
                Task task = scheduled.getTask();
                long interval = task instanceof IntervalTask fixed ? fixed.getIntervalDuration().toMillis() : -1;
                tracks.computeIfAbsent(key(task.getRunnable().toString()), name -> new Track(interval))
                        .observe(task.getLastExecutionOutcome(), now);
            }
        }
    }

    /** 람다·메서드 참조 표기에서 선언 클래스 이름만 남긴다(예: {@code BroadcastAutoEndScheduler}). */
    static String key(String runnable) {
        String name = runnable;
        int lambda = name.indexOf("$$");
        if (lambda >= 0) {
            name = name.substring(0, lambda);
        }
        int at = name.indexOf('@');
        if (at >= 0) {
            name = name.substring(0, at);
        }
        return name.substring(name.lastIndexOf('.') + 1);
    }

    /** {@code 작업=주기ms|실행ms,…|지연ms,…;…}. 값은 소수 첫째 자리까지. */
    synchronized String describe() {
        List<String> parts = new ArrayList<>();
        tracks.forEach((name, track) -> parts.add(describe(name, track)));
        return parts.isEmpty() ? "none" : String.join(";", parts);
    }

    static String describe(String name, Track track) {
        return name + "=" + track.interval + "|" + join(track.executions) + "|" + join(track.lags);
    }

    private static String join(List<Double> values) {
        return String.join(",", values.stream().map(value -> String.format(Locale.ROOT, "%.1f", value)).toList());
    }

    static final class Track {

        private final long interval;
        private final List<Double> executions = new ArrayList<>();
        private final List<Double> lags = new ArrayList<>();
        private Instant started;
        private Instant lastEnd;
        private boolean running;

        Track(long interval) {
            this.interval = interval;
        }

        List<Double> lags() {
            return List.copyOf(lags);
        }

        void observe(TaskExecutionOutcome outcome, Instant now) {
            Instant time = outcome.executionTime();
            if (time == null) {
                return;
            }
            if (!time.equals(started)) {
                boolean endUnseen = running; // 끝을 보지 못하고 다음 실행이 시작됐다: 지난 끝 시각을 몰라 이번 지연은 만들지 않는다
                if (!endUnseen && lastEnd != null && interval >= 0) {
                    lags.add(Duration.between(lastEnd.plusMillis(interval), time).toNanos() / 1e6);
                }
                started = time;
                running = true;
            }
            if (running && outcome.status() != TaskExecutionOutcome.Status.STARTED) {
                executions.add(Duration.between(started, now).toNanos() / 1e6);
                lastEnd = now;
                running = false;
            }
        }
    }
}
