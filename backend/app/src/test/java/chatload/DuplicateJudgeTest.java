package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.DuplicateJudge.Observed;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 같은 발신자·clientMessageId로 두 번 보낸 결과를 DB 저장·실제 전달·요청별 결과로 따로 본다. */
class DuplicateJudgeTest {

    private static Observed observed(int rows, List<Integer> deliveries, List<String> results, int errors) {
        return new Observed(rows, deliveries, results, errors);
    }

    @Test
    void oneRowOneDeliveryPerSubscriberAndOneOfEachResultIsConsistent() {
        assertThat(DuplicateJudge.problems(observed(1, List.of(1, 1, 1), List.of("DUPLICATE", "SENT"), 0))).isEmpty();
    }

    @Test
    void reportsEachViolationSeparately() {
        assertThat(DuplicateJudge.problems(observed(2, List.of(1, 1), List.of("SENT", "DUPLICATE"), 0)))
                .containsExactly("저장 2건");
        assertThat(DuplicateJudge.problems(observed(1, List.of(1, 2), List.of("SENT", "DUPLICATE"), 0)))
                .containsExactly("전달(받은 횟수=연결 수) {1=1, 2=1}");
        assertThat(DuplicateJudge.problems(observed(1, List.of(1, 0), List.of("SENT", "DUPLICATE"), 0)))
                .containsExactly("전달(받은 횟수=연결 수) {0=1, 1=1}");
        assertThat(DuplicateJudge.problems(observed(1, List.of(1), List.of("SENT", "SENT"), 0)))
                .containsExactly("요청 결과 [SENT, SENT]");
        assertThat(DuplicateJudge.problems(observed(1, List.of(1), List.of("SENT"), 1)))
                .containsExactly("요청 결과 [SENT]", "오류 1건");
    }
}
