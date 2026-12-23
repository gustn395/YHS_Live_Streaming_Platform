package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

/** RF-08 비교 통계: 회차 안에서 같은 변형을 먼저 묶고(n=회차 수), 회차별 변화율의 중앙값으로 판정한다. */
class PairedRunsTest {

    @Test
    void oddRunsUseAbbaAndEvenRunsUseBaab() {
        assertThat(PairedRuns.order(1, "none", "partial")).containsExactly("none", "partial", "partial", "none");
        assertThat(PairedRuns.order(2, "none", "partial")).containsExactly("partial", "none", "none", "partial");
    }

    @Test
    void groupsPositionsIntoOneValuePerRun() {
        PairedRuns runs = new PairedRuns();
        runs.add(1, 1, false, 10);
        runs.add(1, 2, true, 22);
        runs.add(1, 3, true, 18);
        runs.add(1, 4, false, 10);
        runs.add(2, 1, true, 12);
        runs.add(2, 2, false, 10);
        runs.add(2, 3, false, 10);
        runs.add(2, 4, true, 12);
        runs.add(3, 1, false, 10);
        runs.add(3, 2, true, 10.5);
        runs.add(3, 3, true, 10.5);
        runs.add(3, 4, false, 10);

        PairedRuns.Result result = runs.result();

        assertThat(result.runs()).isEqualTo(3);
        assertThat(result.changes()).usingElementComparator((a, b) -> Math.abs(a - b) < 1e-9 ? 0 : 1)
                .containsExactly(100.0, 20.0, 5.0);
        assertThat(result.medianChange()).isCloseTo(20.0, within(1e-9));
        assertThat(result.before().median()).isEqualTo(10);
        assertThat(result.after().median()).isEqualTo(12);
        assertThat(result.needsReview()).isTrue();
    }

    /** 위치 효과: 같은 회차·같은 변형의 뒤 위치가 앞 위치보다 얼마나 다른지(%). */
    @Test
    void reportsThePositionDifferenceWithinARun() {
        PairedRuns runs = new PairedRuns();
        runs.add(1, 1, false, 10);
        runs.add(1, 2, true, 20);
        runs.add(1, 3, true, 22);
        runs.add(1, 4, false, 9);

        assertThat(runs.positionDifferences()).containsExactlyInAnyOrder(-10.0, 10.0);
    }

    @Test
    void exactlyTenPercentIsNotReviewed() {
        PairedRuns runs = new PairedRuns();
        runs.add(1, 1, false, 100);
        runs.add(1, 2, true, 110);

        assertThat(runs.result().needsReview()).isFalse();
    }

    @Test
    void refusesARunThatMissesOneVariant() {
        PairedRuns runs = new PairedRuns();
        runs.add(1, 1, false, 100);

        assertThatThrownBy(runs::result).isInstanceOf(IllegalStateException.class).hasMessageContaining("1회차");
    }
}
