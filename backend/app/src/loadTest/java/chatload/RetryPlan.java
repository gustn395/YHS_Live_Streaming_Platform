package chatload;

import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/**
 * 과부하 측정의 재전송 자리. 전체 SEND의 약 5%를 같은 회원이 이미 저장된 자기 메시지를 다시 보내는 데 쓴다. 재전송은 자리를 더하지 않고 전송 일정의 한
 * 자리를 대신하므로, 회원별 요청 간격은 재전송이 없을 때와 같다.
 */
final class RetryPlan {

    /** 이 바퀴 수마다 한 번. */
    private static final int EVERY = 20;

    private RetryPlan() {
    }

    static boolean isRetrySlot(int slot, int senders) {
        return (slot % senders + slot / senders) % EVERY == EVERY - 1; // 바퀴마다 다른 회원이 맡는다
    }

    /** 그 자리의 회원이 보낸 가장 최근 메시지 가운데 다시 보낼 수 있는 것. 없으면 -1이고 그 자리는 새 메시지를 보낸다. */
    static int original(int slot, int senders, IntPredicate resendable) {
        for (int message = slot - senders; message >= 0; message -= senders) {
            if (resendable.test(message)) {
                return message;
            }
        }
        return -1;
    }

    /** 회원마다 실제 전송 시각이 기존 전송 제한(CH-D025, 1초 2건·10초 10건) 안이었는지. 0은 보내지 않은 자리다. */
    static boolean withinSendLimit(long[] startedNanos, int senders) {
        for (int sender = 0; sender < senders; sender++) {
            long[] times = IntStream.iterate(sender, slot -> slot < startedNanos.length, slot -> slot + senders)
                    .mapToLong(slot -> startedNanos[slot]).filter(time -> time != 0).sorted().toArray();
            if (over(times, 2, 1_000_000_000L) || over(times, 10, 10_000_000_000L)) {
                return false;
            }
        }
        return true;
    }

    private static boolean over(long[] times, int limit, long window) {
        for (int i = limit; i < times.length; i++) {
            if (times[i] - times[i - limit] < window) {
                return true;
            }
        }
        return false;
    }
}
