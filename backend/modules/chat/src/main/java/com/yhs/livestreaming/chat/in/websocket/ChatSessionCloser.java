package com.yhs.livestreaming.chat.in.websocket;

import java.time.Duration;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;

/**
 * 마감이 지난 연결을 닫는 일을 맡는다(CH-D070 (4)). 막힌 연결을 닫는 데는 시간이 걸리므로(종료 프레임 전송 제한 50ms) 공용 스케줄러의
 * 스레드에서는 닫지 않고, 스레드 수와 대기열에 상한이 있는 전용 실행기에 넘기기만 한다.
 *
 * <p>대기열이 가득 차면 {@link #MAX_RETRIES}번까지만 다시 넘긴다. 예약은 연결마다 타이머나 대기열 중 한 곳에만 있다. 끝내 넘기지 못하거나
 * 스케줄러가 멈춰도 연결은 닫힌다. 그 연결에 쓰던 스레드가 마감을 보고 직접 닫기 때문이다({@link ErrorThenCloseSession}).
 */
final class ChatSessionCloser implements DisposableBean {

    /** 막힌 연결 하나를 닫는 데 약 51ms라, 가득 찬 대기열을 비우는 데 약 13초(계산값)로 전송 시간 한도와 비슷하다. */
    static final int THREADS = 4;
    private static final int QUEUE_CAPACITY = 1_000;

    /** 모두 더하면 전송 시간 한도와 같은 10초다. */
    private static final Duration RETRY_INTERVAL = Duration.ofMillis(100);
    private static final int MAX_RETRIES = 100;

    private final TaskScheduler scheduler;
    private final ChatLimitWarnings warnings;
    private final Duration retryInterval;
    private final ThreadPoolExecutor executor;

    ChatSessionCloser(TaskScheduler scheduler, ChatLimitWarnings warnings) {
        this(scheduler, warnings, THREADS, QUEUE_CAPACITY, RETRY_INTERVAL);
    }

    /** 테스트가 작은 값으로 포화를 만들 때 직접 쓴다. */
    ChatSessionCloser(TaskScheduler scheduler, ChatLimitWarnings warnings, int threads, int queueCapacity,
                      Duration retryInterval) {
        this.scheduler = scheduler;
        this.warnings = warnings;
        this.retryInterval = retryInterval;
        this.executor = new ThreadPoolExecutor(threads, threads, 1, TimeUnit.MINUTES,
                new LinkedBlockingQueue<>(queueCapacity), new CustomizableThreadFactory("chat-session-closer-"));
        this.executor.allowCoreThreadTimeOut(true);
    }

    /** {@code delay} 뒤에 {@code close}를 전용 스레드에서 부른다. */
    Reservation reserve(Duration delay, Runnable close) {
        Reservation reservation = new Reservation(close);
        reservation.schedule(delay);
        return reservation;
    }

    /** 실행을 기다리는 종료 수. */
    int waiting() {
        return executor.getQueue().size();
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }

    /** 연결 하나의 종료 예약. 타이머 만료와 취소가 겹쳐도 취소한 뒤에는 다시 예약하지 않는다. */
    final class Reservation {

        private final Runnable close;
        private Future<?> timer;
        private int retries;
        private boolean cancelled;

        private Reservation(Runnable close) {
            this.close = close;
        }

        private synchronized void schedule(Duration delay) {
            try {
                timer = scheduler.schedule(this::submit, scheduler.getClock().instant().plus(delay));
            } catch (RejectedExecutionException stopped) { // 서버 종료. 연결은 서버가 모두 닫는다
                timer = null;
            }
        }

        private synchronized void submit() {
            if (cancelled) {
                return;
            }
            try {
                executor.execute(close);
            } catch (RejectedExecutionException full) {
                warnings.warn(ChatLimitWarnings.Reason.CLOSE_QUEUE_FULL);
                if (retries++ < MAX_RETRIES) {
                    schedule(retryInterval);
                }
            }
        }

        /** 타이머와 아직 시작하지 않은 종료를 없앤다. 이미 시작한 종료는 멈추지 않는다. */
        synchronized void cancel() {
            cancelled = true;
            if (timer != null) {
                timer.cancel(false); // 스케줄러의 제거 정책(removeOnCancel)에 따라 큐에서도 빠진다
            }
            executor.remove(close);
        }
    }
}
