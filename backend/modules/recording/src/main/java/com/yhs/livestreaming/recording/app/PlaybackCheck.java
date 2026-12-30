package com.yhs.livestreaming.recording.app;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 재생할 객체가 있는지 정한 수만큼만 함께 확인한다(RC-D082 (4)·(5)). 이름 조회처럼 중단시킬 수 없는 일이 있으므로 확인을 다른 스레드에 맡기고 요청은 정한
 * 시간만 기다린다. 요청이 먼저 끝나도 자리는 확인이 실제로 끝난 뒤에 그 스레드가 한 번만 돌려준다.
 */
@Component
@EnableConfigurationProperties(PlaybackProperties.class)
public class PlaybackCheck {

    private static final Logger log = LoggerFactory.getLogger(PlaybackCheck.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final PlaybackStorage storage;
    private final Duration timeout;
    private final Semaphore slots;
    private final ThreadPoolExecutor executor;

    @Autowired
    public PlaybackCheck(PlaybackStorage storage, PlaybackProperties properties) {
        this(storage, properties.maxConcurrentChecks(), TIMEOUT, daemonThreads());
    }

    PlaybackCheck(PlaybackStorage storage, int maxConcurrent, Duration timeout, ThreadFactory threads) {
        this.storage = storage;
        this.timeout = timeout;
        this.slots = new Semaphore(maxConcurrent);
        // 자리를 얻은 일만 맡기므로 대기열은 자리 수를 넘지 않는다. 앞 일이 자리를 돌려주고 스레드가 비기까지의 짧은 틈에만 쓰인다
        this.executor = new ThreadPoolExecutor(maxConcurrent, maxConcurrent, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(maxConcurrent), threads);
        this.executor.allowCoreThreadTimeOut(true);
    }

    static ThreadFactory daemonThreads() {
        AtomicInteger number = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, "recording-playback-" + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * @return Storage가 객체가 없다고 분명히 답했을 때만 거짓
     * @throws com.yhs.livestreaming.global.error.BusinessException 한도에 찼거나 확인하지 못했다(503)
     */
    public boolean exists(String objectKey) {
        if (!slots.tryAcquire()) {
            throw RecordingErrorCode.PLAYBACK_BUSY.toException();
        }
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        AtomicBoolean returned = new AtomicBoolean();
        Runnable release = () -> {
            if (returned.compareAndSet(false, true)) {
                slots.release();
            }
        };
        try {
            executor.execute(() -> check(objectKey, answer, release));
        } catch (RejectedExecutionException ex) { // 종료 중
            release.run();
            throw RecordingErrorCode.STORAGE_UNAVAILABLE.toException();
        } catch (Throwable ex) { // 스레드를 만들지 못했다. 드물게 일이 대기열에 남아 나중에 실행돼도 자리는 한 번만 돌아간다
            release.run();
            throw ex;
        }
        try {
            return answer.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            log.warn("다시보기 객체 확인이 제한 시간을 넘었다");
        } catch (ExecutionException ex) {
            log.warn("다시보기 객체를 확인하지 못했다: type={}, reason={}", ex.getCause().getClass().getName(),
                    ex.getCause() instanceof PlaybackStorageException ? ex.getCause().getMessage() : "-");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        throw RecordingErrorCode.STORAGE_UNAVAILABLE.toException();
    }

    /** 자리를 먼저 돌려주고 답한다. 답을 받은 요청이 바로 다시 불러도 자기 자리 때문에 거부되지 않는다. */
    private void check(String objectKey, CompletableFuture<Boolean> answer, Runnable release) {
        Boolean found = null;
        Throwable failure = null;
        try {
            found = storage.exists(objectKey);
        } catch (Throwable ex) { // 무엇이 나든 요청에 알리고 스레드를 살려 둔다
            failure = ex;
        }
        release.run();
        if (failure == null) {
            answer.complete(found);
        } else {
            answer.completeExceptionally(failure);
        }
    }

    int freeSlots() {
        return slots.availablePermits();
    }

    /** 새 확인을 받지 않는다. 진행 중인 것은 기다리지 않고, daemon이라 종료를 막지 않는다. */
    @PreDestroy
    void close() {
        executor.shutdown();
    }
}
