package chatload;

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * 이 프로세스의 CPU·힙·GC와 대기열 길이·활성 스레드 수, PC 전체 CPU 사용률을 1초마다 배열에 적는다. 파일에는 측정이 끝난 뒤 {@link #csv()}로 한 번에 쓴다. 시각은 벽시계(ms)라 서버와
 * 도구의 기록을 맞춰 볼 수 있다.
 */
final class ResourceSampler implements AutoCloseable {

    static final String HEADER = "epochMs,cpuMs,heapMb,gcCount,gcMs,inboundQueue,outboundQueue,pcCpuPercent,"
            + "inboundActive,outboundActive";
    private static final int CAPACITY = 3_600;
    private static final int OUTBOUND_QUEUE = 6;

    private final long[][] samples = new long[CAPACITY][];
    private final OperatingSystemMXBean os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private final List<GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();
    private final IntSupplier inboundQueue;
    private final IntSupplier outboundQueue;
    private final IntSupplier inboundActive;
    private final IntSupplier outboundActive;
    /** 표본마다 outbound 대기열 길이를 받는다. */
    private final IntConsumer observer;
    private volatile int count;
    private Thread thread;

    /** 채팅 채널이 없는 프로세스(도구)용. 대기열과 활성 스레드는 0으로 적는다. */
    ResourceSampler() {
        this(() -> 0, () -> 0, () -> 0, () -> 0, queue -> { });
    }

    ResourceSampler(IntSupplier inboundQueue, IntSupplier outboundQueue, IntSupplier inboundActive,
                    IntSupplier outboundActive, IntConsumer observer) {
        this.inboundQueue = inboundQueue;
        this.outboundQueue = outboundQueue;
        this.inboundActive = inboundActive;
        this.outboundActive = outboundActive;
        this.observer = observer;
    }

    ResourceSampler start() {
        thread = new Thread(() -> {
            try {
                while (count < CAPACITY) {
                    long[] sample = sample();
                    samples[count] = sample;
                    count++;
                    observer.accept((int) sample[OUTBOUND_QUEUE]);
                    Thread.sleep(1_000);
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }, "chatload-sampler");
        thread.setDaemon(true);
        thread.start();
        return this;
    }

    /** 표본 수집을 멈춘다. */
    @Override
    public void close() {
        thread.interrupt();
    }

    private long[] sample() {
        Runtime runtime = Runtime.getRuntime();
        long gcCount = 0;
        long gcMillis = 0;
        for (GarbageCollectorMXBean collector : collectors) {
            gcCount += collector.getCollectionCount();
            gcMillis += collector.getCollectionTime();
        }
        return new long[] {System.currentTimeMillis(), os.getProcessCpuTime() / 1_000_000,
                (runtime.totalMemory() - runtime.freeMemory()) >> 20, gcCount, gcMillis, inboundQueue.getAsInt(),
                outboundQueue.getAsInt(), Math.round(os.getCpuLoad() * 100), inboundActive.getAsInt(),
                outboundActive.getAsInt()};
    }

    /** 표본마다 한 항목. 값 순서는 {@link #HEADER}다. */
    String csv() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < count; i++) {
            for (int column = 0; column < samples[i].length; column++) {
                out.append(column == 0 ? "" : ",").append(samples[i][column]);
            }
            out.append(' ');
        }
        return out.toString().trim();
    }
}
