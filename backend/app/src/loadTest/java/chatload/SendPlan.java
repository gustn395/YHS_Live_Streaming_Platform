package chatload;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 집중·분산 비교(RF-08)의 배치. 두 경우 모두 연결마다 방송 하나를 구독하고 회원이 돌아가며 보낸다. 메시지를 보내는 방송만 다르다.
 */
final class SendPlan {

    enum Shape { FOCUS, SPREAD }

    private SendPlan() {
    }

    /** 연결이 구독하는 방송 번호. */
    static int subscription(int connection, int broadcasts) {
        return connection % broadcasts;
    }

    static int target(Shape shape, int message, int broadcasts) {
        return shape == Shape.FOCUS ? 0 : message % broadcasts;
    }

    /** 한 발신자가 {@code windowNanos} 안(시작 포함, 끝 제외)에 가장 많이 보내는 건수. */
    static int busiestWindow(List<SendSchedule.Send> schedule, long windowNanos) {
        Map<Integer, List<Long>> bySender = new HashMap<>();
        schedule.forEach(send -> bySender.computeIfAbsent(send.sender(), s -> new ArrayList<>())
                .add(send.offsetNanos()));
        int busiest = 0;
        for (List<Long> times : bySender.values()) {
            int first = 0;
            for (int last = 0; last < times.size(); last++) {
                while (times.get(last) - times.get(first) >= windowNanos) {
                    first++;
                }
                busiest = Math.max(busiest, last - first + 1);
            }
        }
        return busiest;
    }
}
