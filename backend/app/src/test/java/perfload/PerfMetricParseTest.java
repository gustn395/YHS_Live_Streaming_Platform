package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** 관리 포트 지표를 읽지 못하면 0으로 바꾸지 않고 측정 실패로 끝내는지 확인한다(RF-D017 (1)). */
class PerfMetricParseTest {

    private static final String BODY = "{\"name\":\"hikaricp.connections.acquire\",\"measurements\":["
            + "{\"statistic\":\"COUNT\",\"value\":0.0},{\"statistic\":\"TOTAL_TIME\",\"value\":1.5E-4}]}";

    @Test
    void 정상_응답의_값은_0도_그대로_읽는다() {
        Map<String, Double> values = PerfBaselineMain.measurements("hikaricp.connections.acquire", 200, BODY);

        assertThat(PerfBaselineMain.required(values, "hikaricp.connections.acquire", "COUNT")).isZero();
        assertThat(PerfBaselineMain.required(values, "hikaricp.connections.acquire", "TOTAL_TIME")).isEqualTo(1.5E-4);
    }

    @Test
    void 정상이_아닌_응답은_측정_실패다() {
        assertThatThrownBy(() -> PerfBaselineMain.measurements("hikaricp.connections.acquire", 401, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("hikaricp.connections.acquire")
                .hasMessageContaining("401");
    }

    @Test
    void 필수_통계가_없으면_측정_실패다() {
        Map<String, Double> values = PerfBaselineMain.measurements("hikaricp.connections.acquire", 200, "{\"measurements\":[]}");

        assertThatThrownBy(() -> PerfBaselineMain.required(values, "hikaricp.connections.acquire", "COUNT"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("COUNT");
    }
}
