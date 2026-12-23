package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.SendPlan.Shape;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** 집중(S2)·분산(S3)은 보내는 방송만 다르고 연결·구독·발신자 분포는 같아야 한다. */
class SendPlanTest {

    @Test
    void focusAndSpreadDifferOnlyInTheTargetBroadcast() {
        for (Shape shape : Shape.values()) {
            for (int broadcast = 0; broadcast < 20; broadcast++) {
                int b = broadcast;
                assertThat(IntStream.range(0, 100).filter(c -> SendPlan.subscription(c, 20) == b).count())
                        .as("방송마다 구독 5개").isEqualTo(5);
            }
        }
        assertThat(IntStream.range(0, 200).map(m -> SendPlan.target(Shape.FOCUS, m, 20)).distinct().toArray())
                .containsExactly(0);
        assertThat(IntStream.range(0, 200).map(m -> SendPlan.target(Shape.SPREAD, m, 20)).distinct().count())
                .isEqualTo(20);
    }

    /** 20건/s 방송 20개에 고르게: 방송마다 받는 메시지 수가 같다. 발신자 순환과 맞물려 한쪽으로 쏠리지 않는다. */
    @Test
    void spreadIsEven() {
        for (int broadcast = 0; broadcast < 20; broadcast++) {
            int b = broadcast;
            assertThat(IntStream.range(0, 4_800).filter(m -> SendPlan.target(Shape.SPREAD, m, 20) == b).count())
                    .isEqualTo(240);
        }
    }

    /** 회원별 제한(1초 2건, 10초 10건)을 일정에서 미리 확인한다. */
    @Test
    void findsTheBusiestWindowOfOneSender() {
        List<SendSchedule.Send> schedule = SendSchedule.create(80, 60, 100, 2);

        assertThat(SendPlan.busiestWindow(schedule, 1_000_000_000L)).isLessThanOrEqualTo(2);
        assertThat(SendPlan.busiestWindow(schedule, 10_000_000_000L)).isLessThanOrEqualTo(9);
        assertThat(SendPlan.busiestWindow(List.of(new SendSchedule.Send(0, 1), new SendSchedule.Send(5, 1),
                new SendSchedule.Send(6, 2), new SendSchedule.Send(10, 1)), 10)).as("창은 시작을 포함하고 끝을 뺀다").isEqualTo(2);
    }
}
