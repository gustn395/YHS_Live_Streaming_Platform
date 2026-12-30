package com.yhs.livestreaming.recording.in;

import com.yhs.livestreaming.recording.app.BroadcastEndBackfillService;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 방송 종료 시각 채우기의 실행(RC-D081). 기동이 끝난 뒤 전용 스레드에서 하므로 실패해도 Backend의 기동과 다른 작업에 영향이 없다. 한 회차를
 * 실패 없이 마치면 스레드를 없애고, 실패하면 1분부터 두 배씩 최대 30분을 기다려 새 회차를 시작한다. Storage 설정과 관계없다.
 */
@Component
public class BroadcastEndBackfillRunner {

    private static final Logger log = LoggerFactory.getLogger(BroadcastEndBackfillRunner.class);

    private final BooleanSupplier round;
    private final Runnable cancel;
    private final Duration longestWait;
    private final Duration stopWait;
    private final ThreadFactory threads;
    private Duration nextWait;
    private ScheduledThreadPoolExecutor executor;
    private boolean stopped;

    @Autowired
    BroadcastEndBackfillRunner(BroadcastEndBackfillService service) {
        this(service::runOnce, service::stop, Duration.ofMinutes(1), Duration.ofMinutes(30), Duration.ofSeconds(5),
                BroadcastEndBackfillRunner::daemonThread);
    }

    /**
     * @param round  실패 없이 마쳤으면 참
     * @param cancel 진행 중인 회차에 끝내라고 알린다
     */
    BroadcastEndBackfillRunner(BooleanSupplier round, Runnable cancel, Duration firstWait, Duration longestWait,
                               Duration stopWait, ThreadFactory threads) {
        this.round = round;
        this.cancel = cancel;
        this.nextWait = firstWait;
        this.longestWait = longestWait;
        this.stopWait = stopWait;
        this.threads = threads;
    }

    static Thread daemonThread(Runnable task) {
        Thread thread = new Thread(task, "recording-end-backfill");
        thread.setDaemon(true);
        return thread;
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start() {
        if (executor != null || stopped) {
            return;
        }
        executor = new ScheduledThreadPoolExecutor(1, threads);
        // 기본값은 종료한 뒤에도 예약한 재시도를 기다렸다가 실행하는 것이다
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        try {
            executor.execute(this::run);
        } catch (Throwable ex) { // 스레드를 만들지 못해도 기동을 막지 않는다(RC-D081 (5))
            log.error("방송 종료 시각 채우기를 시작하지 못했다. 다음 기동이 다시 한다: type={}", ex.getClass().getName());
        }
    }

    private void run() {
        boolean done = false;
        try {
            done = round.getAsBoolean();
        } catch (Throwable ex) { // Error도 잡는다. 놓치면 실행기가 삼켜 재시도가 조용히 끊긴다
            log.error("방송 종료 시각 채우기 실패: type={}", ex.getClass().getName());
        }
        afterRound(done);
    }

    private synchronized void afterRound(boolean done) {
        if (stopped) {
            return;
        }
        if (done) {
            executor.shutdown();
            return;
        }
        log.warn("방송 종료 시각을 {}초 뒤 다시 채운다", nextWait.toSeconds());
        executor.schedule(this::run, nextWait.toMillis(), TimeUnit.MILLISECONDS);
        Duration doubled = nextWait.multipliedBy(2);
        nextWait = doubled.compareTo(longestWait) < 0 ? doubled : longestWait;
    }

    /** 예약한 재시도를 버리고 진행 중인 묶음만 잠시 기다린다. 저장 중인 DB 작업을 중단시키지 않는다. */
    @PreDestroy
    public void stop() {
        cancel.run();
        ScheduledThreadPoolExecutor running;
        synchronized (this) {
            stopped = true;
            running = executor;
        }
        if (running == null) {
            return;
        }
        running.shutdown();
        try {
            if (!running.awaitTermination(stopWait.toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("방송 종료 시각 채우기가 끝나지 않은 채 종료한다. 다음 기동이 이어서 한다");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
