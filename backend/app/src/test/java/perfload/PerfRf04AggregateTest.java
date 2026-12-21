package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

/** 반복 실행 TSV를 묶어 변형별 중앙값과 기준 변형 대비 증감률을 만든다(RF-D022 (9) 종합 비교표의 원자료). */
class PerfRf04AggregateTest {

    private static String row(int run, String variant, double value) {
        return String.join("\t", "list", "E2", "baseline", String.valueOf(run), "abc", variant, "목록 깊은(522)",
                "p95_ms", String.valueOf(value));
    }

    @Test
    void 같은_경우와_지표를_변형별로_묶고_기준_변형_대비_증감률을_구한다() {
        List<PerfRf04Aggregate.Comparison> comparisons = PerfRf04Aggregate.compare(List.of(
                row(1, "none", 10), row(2, "none", 12), row(3, "none", 11),
                row(1, "c1", 5), row(2, "c1", 6), row(3, "c1", 7)));

        assertThat(comparisons).hasSize(2);
        PerfRf04Aggregate.Comparison base = comparisons.get(0);
        PerfRf04Aggregate.Comparison c1 = comparisons.get(1);
        assertThat(base.variant()).isEqualTo("none");
        assertThat(base.summary().median()).isEqualTo(11.0);
        assertThat(base.changePercent()).isNaN();
        assertThat(c1.variant()).isEqualTo("c1");
        assertThat(c1.summary().median()).isEqualTo(6.0);
        assertThat(c1.changePercent()).isCloseTo(-45.45, within(0.01));
        assertThat(c1.overlapsBase()).isFalse();
    }

    @Test
    void 기준_변형이_없으면_baseline_시나리오를_기준으로_쓴다() {
        List<PerfRf04Aggregate.Comparison> comparisons = PerfRf04Aggregate.compare(List.of(
                row(1, "pool-20", 8), row(1, "baseline", 10)));

        assertThat(comparisons.get(0).variant()).isEqualTo("baseline");
        assertThat(comparisons.get(1).changePercent()).isCloseTo(-20.0, within(1e-9));
    }

    @Test
    void 빈_줄은_건너뛴다() {
        assertThat(PerfRf04Aggregate.compare(List.of("", row(1, "none", 1)))).hasSize(1);
    }
}
