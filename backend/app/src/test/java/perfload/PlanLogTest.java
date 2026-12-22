package perfload;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * auto_explain(JSON) 로그에서 실행 계획 요약만 뽑는지 확인한다(RF-D022 (3), ④ 설계 DQ3). 바인딩 값("Query Parameters")은 결과에
 * 남기지 않는다.
 */
class PlanLogTest {

    @Test
    void 바인딩_자리가_수천_개인_긴_문장도_읽는다() {
        // 대기 회원 정리는 한 번에 최대 500개를 IN ($1, …)으로 지운다. 측정 데이터에서 이보다 훨씬 긴 문장도 나온다.
        StringBuilder in = new StringBuilder();
        for (int i = 1; i <= 5_000; i++) {
            in.append(i == 1 ? "" : ",").append('$').append(i);
        }
        String text = "delete from members m1_0 where m1_0.id in (" + in + ")";
        String log = String.join("\n", "2026-12-21 06:30:01.123 UTC [81] LOG:  duration: 1.000 ms  plan:", "\t{",
                "\t  \"Query Text\": \"" + text + "\",", "\t  \"Plan\": {", "\t    \"Node Type\": \"Delete\",",
                "\t    \"Actual Total Time\": 0.9,", "\t    \"Shared Hit Blocks\": 1,", "\t    \"Shared Read Blocks\": 0",
                "\t  }", "\t}");

        List<PlanLog.Plan> plans = PlanLog.parse(log);

        assertThat(plans).hasSize(1);
        assertThat(plans.get(0).queryText()).isEqualTo(text);
    }

    private static final String LOG = String.join("\n",
            "2026-12-21 06:30:00.000 UTC [77] LOG:  checkpoint starting: time",
            "2026-12-21 06:30:01.123 UTC [81] LOG:  duration: 12.345 ms  plan:",
            "\t{",
            "\t  \"Query Text\": \"select b1_0.id,b1_0.title from broadcasts b1_0 where b1_0.title ilike $1 escape '\\\\' "
                    + "order by b1_0.id desc offset $2 rows fetch first $3 rows only\",",
            "\t  \"Query Parameters\": \"$1 = '%secret-keyword%', $2 = '0', $3 = '20'\",",
            "\t  \"Plan\": {",
            "\t    \"Node Type\": \"Limit\",",
            "\t    \"Actual Total Time\": 12.001,",
            "\t    \"Actual Rows\": 20,",
            "\t    \"Shared Hit Blocks\": 410,",
            "\t    \"Shared Read Blocks\": 3,",
            "\t    \"Plans\": [",
            "\t      {",
            "\t        \"Node Type\": \"Index Scan\",",
            "\t        \"Index Name\": \"ix_broadcasts_status_created_at\",",
            "\t        \"Actual Total Time\": 11.5,",
            "\t        \"Actual Rows\": 20,",
            "\t        \"Rows Removed by Filter\": 4980,",
            "\t        \"Shared Hit Blocks\": 400,",
            "\t        \"Shared Read Blocks\": 3",
            "\t      },",
            "\t      {",
            "\t        \"Node Type\": \"Seq Scan\",",
            "\t        \"Actual Total Time\": 0.2,",
            "\t        \"Actual Rows\": 1,",
            "\t        \"Rows Removed by Filter\": 20,",
            "\t        \"Shared Hit Blocks\": 10,",
            "\t        \"Shared Read Blocks\": 0",
            "\t      }",
            "\t    ]",
            "\t  }",
            "\t}",
            "2026-12-21 06:30:02.000 UTC [81] LOG:  duration: 0.500 ms  plan:",
            "\t{",
            "\t  \"Query Text\": \"select count(b1_0.id) from broadcasts b1_0\",",
            "\t  \"Plan\": {",
            "\t    \"Node Type\": \"Aggregate\",",
            "\t    \"Actual Total Time\": 0.45,",
            "\t    \"Actual Rows\": 1,",
            "\t    \"Shared Hit Blocks\": 7,",
            "\t    \"Shared Read Blocks\": 0",
            "\t  }",
            "\t}");

    @Test
    void 로그의_계획마다_실행_시간과_버퍼와_스캔_정보를_뽑는다() {
        List<PlanLog.Plan> plans = PlanLog.parse(LOG);

        assertThat(plans).hasSize(2);
        PlanLog.Plan list = plans.get(0);
        assertThat(list.durationMs()).isEqualTo(12.345);
        assertThat(list.totalTimeMs()).isEqualTo(12.001);
        assertThat(list.sharedHit()).isEqualTo(410);
        assertThat(list.sharedRead()).isEqualTo(3);
        assertThat(list.rowsRemovedByFilter()).isEqualTo(5000);
        assertThat(list.nodes()).containsExactly("Limit", "Index Scan(ix_broadcasts_status_created_at)", "Seq Scan");
        assertThat(list.countQuery()).isFalse();
        assertThat(plans.get(1).countQuery()).isTrue();
        assertThat(plans.get(1).nodes()).containsExactly("Aggregate");
    }

    @Test
    void 바인딩_값은_어디에도_남기지_않는다() {
        List<PlanLog.Plan> plans = PlanLog.parse(LOG);

        assertThat(plans.get(0).toString()).doesNotContain("secret-keyword");
        assertThat(plans.get(0).queryText()).contains("ilike $1").doesNotContain("secret-keyword");
    }

    @Test
    void 계획이_없는_로그는_빈_목록이다() {
        assertThat(PlanLog.parse("2026-12-21 LOG:  database system is ready to accept connections")).isEmpty();
    }
}
