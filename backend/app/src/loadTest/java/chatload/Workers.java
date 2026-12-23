package chatload;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 측정 하나가 쓰는 작업 스레드. 측정이 어떻게 끝나든 중단하고 끝날 때까지 상한 안에서 기다린다. 한 스레드에서 쓴다. */
final class Workers implements AutoCloseable {

    interface Task {
        void run() throws Exception;
    }

    private final List<Thread> threads = new ArrayList<>();
    private final long waitMillis;
    private boolean stopped;

    Workers(long waitMillis) {
        this.waitMillis = waitMillis;
    }

    Thread start(String name, Task task) {
        Thread thread = new Thread(null, () -> {
            try {
                task.run();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        }, name, 256 * 1024);
        thread.setDaemon(true);
        threads.add(thread);
        thread.start();
        return thread;
    }

    /** 모두 중단하고 합쳐서 {@code waitMillis}까지 기다린 뒤, 아직 끝나지 않은 스레드 수를 돌려준다. */
    long stop() {
        stopped = true;
        threads.forEach(Thread::interrupt);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis);
        try {
            for (Thread thread : threads) {
                TimeUnit.NANOSECONDS.timedJoin(thread, deadline - System.nanoTime());
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return threads.stream().filter(Thread::isAlive).count();
    }

    /** {@link #stop}으로 결과를 받지 않았으면 여기서 정리한다. 측정이 이미 예외로 끝나는 중이면 이 예외는 그 예외에 덧붙는다. */
    @Override
    public void close() {
        long left = stopped ? 0 : stop();
        if (left > 0) {
            throw new IllegalStateException("끝나지 않은 작업 스레드 " + left + "개");
        }
    }
}
