package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PerfRf08MainTest {

    /** 중단된 회차의 파일은 집계에 들어가지 않고, 위치가 다른 같은 변형은 한 값으로 묶인다. */
    @Test
    void aggregatesFinishedRunsOnly(@TempDir Path directory) throws Exception {
        Files.write(directory.resolve("run-1.tsv"), List.of("1\t1\tnone\t목록\tp50_ms\t10", "1\t2\tpartial\t목록\tp50_ms\t6",
                "1\t3\tpartial\t목록\tp50_ms\t4", "1\t4\tnone\t목록\tp50_ms\t10", "1\t0\tnone\t목록\tlist_nodes\tLimit"));
        Files.writeString(directory.resolve("run-2-ABORTED.txt"), "2\t1\tnone\t목록\tp50_ms\t999");

        assertThat(PerfRf08Main.aggregate(directory)).contains("회차 1개",
                "| 목록 | p50_ms | 10.000 (10.000~10.000) | 5.000 (5.000~5.000) | -50.0% |", "목록 | list_nodes | none: Limit");
    }

    @Test
    void differentResponseStopsTheRun() {
        assertThatThrownBy(() -> PerfRf08Main.requireSame("응답", "[1,2]", "[2,1]"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("응답");
        PerfRf08Main.requireSame("응답", "[1,2]", "[1,2]");
    }

    /** 예상 행 수는 LIMIT이 아니라 테이블을 읽는 노드의 값이어야 원인을 설명할 수 있다. */
    @Test
    void readsTheScanEstimateNotTheLimit() {
        String log = """
                LOG:  duration: 36.400 ms  plan:
                {
                  "Query Text": "select * from chat_messages",
                  "Plan": {
                    "Node Type": "Limit",
                    "Total Cost": 5.67,
                    "Plan Rows": 31,
                    "Actual Rows": 31,
                    "Plans": [
                      {
                        "Node Type": "Index Scan",
                        "Index Name": "chat_messages_pkey",
                        "Total Cost": 16037.42,
                        "Plan Rows": 94798,
                        "Actual Rows": 31,
                        "Rows Removed by Filter": 270002
                      }
                    ]
                  }
                }
                """;
        PlanLog.Plan plan = PlanLog.parse(log).get(0);

        assertThat(plan.scanPlanRows()).isEqualTo(94798);
        assertThat(plan.scanActualRows()).isEqualTo(31);
        assertThat(plan.totalCost()).isEqualTo(5.67);
        assertThat(plan.rowsRemovedByFilter()).isEqualTo(270002);
    }
}
