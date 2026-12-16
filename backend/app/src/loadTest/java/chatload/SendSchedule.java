package chatload;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 전송 일정. 초당 건수를 같은 간격의 칸으로 나누고 칸 가운데에서 앞뒤 25%까지 흔든다. 발신 회원은 돌아가며 맡는다. 같은 seed면 일정이 같아 실행마다
 * 전송 패턴이 같다.
 */
public final class SendSchedule {

    private static final double JITTER = 0.25;

    public record Send(long offsetNanos, int sender) {
    }

    private SendSchedule() {
    }

    public static List<Send> create(int ratePerSecond, int seconds, int senders, long seed) {
        Random random = new Random(seed);
        double interval = 1_000_000_000.0 / ratePerSecond;
        int count = ratePerSecond * seconds;
        List<Send> sends = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double jitter = (random.nextDouble() * 2 - 1) * JITTER;
            sends.add(new Send((long) ((i + 0.5 + jitter) * interval), i % senders));
        }
        return sends;
    }
}
