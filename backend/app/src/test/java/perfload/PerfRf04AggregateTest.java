package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

    @Test
    void 같은_실행의_반복_기록은_실행별로_먼저_요약해_표본_하나로_센다() {
        List<PerfRf04Aggregate.Comparison> comparisons = PerfRf04Aggregate.compare(List.of(
                row(1, "none", 1), row(1, "none", 1), row(1, "none", 100), row(2, "none", 3)));

        PerfStats.Summary summary = comparisons.get(0).summary();
        assertThat(summary.count()).isEqualTo(2);
        assertThat(summary.max()).isEqualTo(3.0);
    }

    @Test
    void 기준_중앙값이_0이라_증감률이_없어도_보고서의_비교_행에는_범위_겹침을_쓰고_기준_행은_빈칸으로_둔다(@TempDir Path dir)
            throws Exception {
        Files.write(dir.resolve("rf04-list-1.tsv"), List.of(row(1, "none", 0), row(2, "none", 0), row(1, "c1", 5),
                row(2, "c1", 6)));

        List<String> report = Files.readAllLines(PerfRf04Aggregate.write(dir));

        assertThat(report).anySatisfy(line -> assertThat(line).contains("| none | 2 |").endsWith("| - | - | abc |"));
        assertThat(report).anySatisfy(line -> assertThat(line).contains("| c1 | 2 |").endsWith("| - | 안 겹침 | abc |"));
    }
}
