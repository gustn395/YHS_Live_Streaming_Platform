package com.yhs.livestreaming.recording.app;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * 여러 일을 정한 수만큼만 함께 하고 모두 끝날 때까지 기다린다(RC-D037). 할 일이 있을 때만 전용 스레드를 만들고 돌아가기 전에 정리한다.
 * 중지할 방송이 생기는 것은 드물어 스레드를 늘 띄워 두지 않는다. 스레드 수만큼만 작업을 맡기고 각자 목록에서 다음 일을 가져가므로
 * 대기열이 쌓이지 않는다.
 */
final class ParallelCalls {

    /** 이 클래스의 일을 테스트가 가상 시간으로 바꿔 넣는 자리. */
    @FunctionalInterface
    interface Runner {
        <T> void forEach(int limit, List<T> items, BooleanSupplier exhausted, Consumer<T> work);
    }

    /** 중단됐을 때 진행 중인 요청이 정리되기를 기다리는 시간. 검사 스레드의 종료 대기(5초)보다 짧다. */
    private static final int CANCEL_WAIT_SECONDS = 3;

    private final String threadPrefix;

    ParallelCalls(String threadPrefix) {
        this.threadPrefix = threadPrefix;
    }

    /**
     * 시작한 일이 모두 끝난 뒤 돌아오므로 늦은 결과가 다음 호출과 섞이지 않는다. 기다리는 스레드가 중단될 때(앱 종료)만 다르다. 새 일을
     * 시작하지 않고 진행 중인 일을 중단시킨 뒤 최대 {@value #CANCEL_WAIT_SECONDS}초 기다리고, 중단 표시를 남기고 돌아온다.
     *
     * @param exhausted 참이면 새 일을 시작하지 않는다. 여러 스레드가 부른다
     * @param work      여러 스레드가 서로 다른 항목으로 함께 부른다. 예외가 나도 나머지를 하고 마지막에 처음 것을 던진다
     */
    <T> void forEach(int limit, List<T> items, BooleanSupplier exhausted, Consumer<T> work) {
        if (items.isEmpty()) {
            return;
        }
        int workers = Math.min(limit, items.size());
        AtomicInteger next = new AtomicInteger();
        AtomicInteger number = new AtomicInteger();
        AtomicReference<RuntimeException> failure = new AtomicReference<>();
        Runnable worker = () -> {
            while (!Thread.currentThread().isInterrupted() && !exhausted.getAsBoolean()) {
                int index = next.getAndIncrement();
                if (index >= items.size()) {
                    return;
                }
                try {
                    work.accept(items.get(index));
                } catch (RuntimeException ex) {
                    failure.compareAndSet(null, ex);
                }
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(workers,
                task -> new Thread(task, threadPrefix + number.incrementAndGet()));
        try {
            List<Future<?>> running = Stream.<Future<?>>generate(() -> pool.submit(worker)).limit(workers).toList();
            for (Future<?> each : running) {
                each.get();
            }
        } catch (InterruptedException ex) {
            cancel(pool);
            return;
        } catch (ExecutionException ex) {
            throw new IllegalStateException(ex.getCause());
        } finally {
            pool.shutdownNow();
        }
        if (failure.get() != null) {
            throw failure.get();
        }
    }

    private static void cancel(ExecutorService pool) {
        pool.shutdownNow();
        try {
            pool.awaitTermination(CANCEL_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            // 아래에서 중단 표시를 남긴다
        }
        Thread.currentThread().interrupt();
    }
}
