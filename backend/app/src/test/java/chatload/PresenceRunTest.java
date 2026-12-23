package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.Rf08Main.Report;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PresenceRunTest {

    private static final RefreshResult DONE = new RefreshResult(2_000, 10, 0, 900, 10, 0, 800);

    @Test
    void completeRefreshesAreSamples() throws Exception {
        Report report = new Report();
        assertThat(PresenceRun.measure(report, DONE::text, 10)).isTrue();

        assertThat(report.problems()).isEmpty();
        assertThat(report.metrics()).contains("presence_10_total_p99_ms\t2.000", "presence_10_redis_p50_ms\t0.800");
    }

    /**
     * 쓰기 실패·SQL 실패·건너뛴 방송 확인·시간 초과·대상 밖 방송까지 갱신. 남은 서버 작업이 다음 갱신에 섞일 수 있으므로 거기서 멈추고 분위수를 내지 않는다.
     */
    @ParameterizedTest
    @CsvSource({"10,0,9,1", "10,1,10,0", "1,0,10,0", "10,0,9,0", "1000,0,10,0"})
    void incompleteRefreshStopsTheMeasurement(long statements, long failedStatements, long written, long failedWrites)
            throws Exception {
        Report report = new Report();
        int[] calls = {0};
        RefreshResult broken = new RefreshResult(9_000, statements, failedStatements, 900, written, failedWrites, 800);

        assertThat(PresenceRun.measure(report, () -> (++calls[0] == 5 ? broken : DONE).text(), 10)).isFalse();
        assertThat(calls[0]).isEqualTo(5);
        assertThat(report.problems()).hasSize(1);
        assertThat(report.metrics()).isEmpty();
    }
}
