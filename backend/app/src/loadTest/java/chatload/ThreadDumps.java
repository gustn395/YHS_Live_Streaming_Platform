package chatload;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 처음 처리가 밀린 원인을 찾기 위한 스레드 덤프(CH-D065 (7)). outbound 대기열이 {@value #QUEUE_THRESHOLD}건을 넘을 때만,
 * {@value #MIN_INTERVAL_SECONDS}초 이상 간격으로 최대 {@value #MAX_DUMPS}번 남긴다. 덤프하는 동안 서버의 모든 스레드가 잠깐 멈출 수 있어 측정을
 * 흔들 수 있다. 그래서 횟수와 걸린 시간을 결과에 함께 적는다. 파일로 쓰지 못한 시도도 서버를 멈추므로 간격·최대 횟수·걸린 시간에 넣는다.
 */
final class ThreadDumps {

    static final int QUEUE_THRESHOLD = 10_000;
    static final int MIN_INTERVAL_SECONDS = 10;
    static final int MAX_DUMPS = 5;

    private final Path directory;
    private volatile int attempts;
    private volatile int count;
    private volatile long totalNanos;
    private long lastNanos;

    ThreadDumps(Path directory) {
        this.directory = directory;
    }

    /** 자원 표본을 잴 때마다 같은 스레드에서 부른다. */
    void sampled(int outboundQueue, long nanos) {
        if (outboundQueue <= QUEUE_THRESHOLD || attempts == MAX_DUMPS
                || attempts > 0 && nanos - lastNanos < MIN_INTERVAL_SECONDS * 1_000_000_000L) {
            return;
        }
        long start = System.nanoTime();
        ThreadInfo[] threads = ManagementFactory.getThreadMXBean().dumpAllThreads(false, false);
        long dumpNanos = System.nanoTime() - start;
        lastNanos = nanos;
        totalNanos += dumpNanos;
        attempts++;
        StringBuilder text = new StringBuilder("epochMs=" + System.currentTimeMillis() + " outboundQueue=" + outboundQueue
                + " dumpMillis=" + dumpNanos / 1_000_000 + "\n");
        for (ThreadInfo thread : threads) {
            text.append("\n\"").append(thread.getThreadName()).append("\" ").append(thread.getThreadState());
            if (thread.getLockName() != null) {
                text.append(" on ").append(thread.getLockName()).append(" owned by ").append(thread.getLockOwnerName());
            }
            for (StackTraceElement frame : thread.getStackTrace()) {
                text.append("\n    at ").append(frame);
            }
            text.append('\n');
        }
        try {
            Files.writeString(directory.resolve("threads-%d.txt".formatted(count + 1)), text);
        } catch (IOException failed) {
            System.err.println("스레드 덤프를 쓰지 못했다: " + failed); // 자원 표본은 계속 모아야 한다
            return;
        }
        count++;
    }

    /** 파일로 남긴 덤프 수. */
    int count() {
        return count;
    }

    /** 파일로 쓰지 못한 것까지 덤프를 시도한 수. */
    int attempts() {
        return attempts;
    }

    long totalNanos() {
        return totalNanos;
    }

    long totalMillis() {
        return totalNanos / 1_000_000;
    }
}
