package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

/** RF-04 반복 측정 요약: 중앙값·사분위·최소·최대와 증감률(RF-D022 (3)·(9)). */
class PerfStatsTest {

    @Test
    void 홀수_표본의_중앙값과_사분위는_선형_보간으로_구한다() {
        PerfStats.Summary summary = PerfStats.summarize(List.of(5.0, 1.0, 3.0, 2.0, 4.0));

        assertThat(summary.median()).isEqualTo(3.0);
        assertThat(summary.q1()).isEqualTo(2.0);
        assertThat(summary.q3()).isEqualTo(4.0);
        assertThat(summary.min()).isEqualTo(1.0);
        assertThat(summary.max()).isEqualTo(5.0);
        assertThat(summary.count()).isEqualTo(5);
    }

    @Test
    void 짝수_표본의_중앙값은_가운데_두_값의_평균이다() {
        PerfStats.Summary summary = PerfStats.summarize(List.of(10.0, 40.0, 20.0, 30.0));

        assertThat(summary.median()).isEqualTo(25.0);
        assertThat(summary.q1()).isCloseTo(17.5, within(1e-9));
        assertThat(summary.q3()).isCloseTo(32.5, within(1e-9));
        assertThat(summary.iqr()).isCloseTo(15.0, within(1e-9));
    }

    @Test
    void 빈_표본은_요약하지_않는다() {
        assertThatThrownBy(() -> PerfStats.summarize(List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 증감률은_개선_전_대비_백분율이다() {
        assertThat(PerfStats.changePercent(20.0, 15.0)).isCloseTo(-25.0, within(1e-9));
        assertThat(PerfStats.changePercent(20.0, 30.0)).isCloseTo(50.0, within(1e-9));
    }

    @Test
    void 개선_전_값이_0이면_증감률을_정하지_않는다() {
        assertThat(PerfStats.changePercent(0.0, 3.0)).isNaN();
    }

    @Test
    void 두_분포의_범위가_겹치는지_알려준다() {
        PerfStats.Summary before = PerfStats.summarize(List.of(10.0, 11.0, 12.0));
        PerfStats.Summary after = PerfStats.summarize(List.of(7.0, 8.0, 9.0));
        PerfStats.Summary close = PerfStats.summarize(List.of(9.0, 10.5, 11.0));

        assertThat(PerfStats.rangesOverlap(before, after)).isFalse();
        assertThat(PerfStats.rangesOverlap(before, close)).isTrue();
    }
}
